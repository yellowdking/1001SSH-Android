package com.gravityssh.app.ssh

import com.gravityssh.app.model.ProxyConfig
import com.gravityssh.app.vault.CryptoUtils
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.util.Base64

internal object ProxyHandshakes {

    private val HTTP_OK_RE = Regex("^HTTP/1\\.[01]\\s+200(?:\\s.*)?$")
    internal const val MAX_HTTP_HEADER_LINES = 64
    internal const val MAX_HTTP_HEADER_BYTES = 32 * 1024
    private const val MAX_SINGLE_HEADER_LINE_CHARS = 4096

    fun socks5(
        input: InputStream,
        out: OutputStream,
        proxy: ProxyConfig,
        targetHost: String,
        targetPort: Int,
        deadlineNs: Long = 0L,
        setSoTimeout: ((Int) -> Unit)? = null
    ) {
        val cleanHost = sanitizeTargetHost(targetHost).removeSurrounding("[", "]")
        val hasAuth = proxy.username.isNotEmpty() || proxy.password.isNotEmpty()
        out.write(if (hasAuth) byteArrayOf(0x05, 0x02, 0x00, 0x02) else byteArrayOf(0x05, 0x01, 0x00))
        out.flush()

        val methodResp = readExact(input, 2, deadlineNs, setSoTimeout)
        if (methodResp[0].toInt() != 0x05) throw IOException("SOCKS5 协议版本错误")
        when (methodResp[1].toInt() and 0xFF) {
            0x00 -> Unit
            0x02 -> {
                val u = proxy.username.toByteArray(Charsets.UTF_8)
                val p = proxy.password.toByteArray(Charsets.UTF_8)
                var authReq: ByteArray? = null
                try {
                    if (u.size > 255 || p.size > 255) throw IOException("SOCKS5 凭据过长")
                    authReq = ByteArray(3 + u.size + p.size)
                    authReq[0] = 0x01
                    authReq[1] = u.size.toByte()
                    System.arraycopy(u, 0, authReq, 2, u.size)
                    authReq[2 + u.size] = p.size.toByte()
                    System.arraycopy(p, 0, authReq, 3 + u.size, p.size)
                    out.write(authReq)
                    out.flush()
                } finally {
                    CryptoUtils.zero(u)
                    CryptoUtils.zero(p)
                    CryptoUtils.zero(authReq)
                }
                if (readExact(input, 2, deadlineNs, setSoTimeout)[1].toInt() != 0x00) {
                    throw IOException("SOCKS5 代理鉴权失败")
                }
            }
            else -> throw IOException("SOCKS5 代理拒绝认证方式")
        }

        val req = buildSocks5ConnectRequest(cleanHost, targetPort)
        out.write(req)
        out.flush()

        val head = readExact(input, 4, deadlineNs, setSoTimeout)
        if (head[1].toInt() != 0x00) throw IOException("SOCKS5 连接目标失败 (code=${head[1].toInt() and 0xFF})")
        val addrLen = when (val atyp = head[3].toInt() and 0xFF) {
            0x01 -> 4
            0x03 -> readExact(input, 1, deadlineNs, setSoTimeout)[0].toInt() and 0xFF
            0x04 -> 16
            else -> throw IOException("SOCKS5 未知地址类型: $atyp")
        }
        readExact(input, addrLen + 2, deadlineNs, setSoTimeout)
    }

    fun httpConnect(
        input: InputStream,
        out: OutputStream,
        proxy: ProxyConfig,
        targetHost: String,
        targetPort: Int,
        deadlineNs: Long = 0L,
        setSoTimeout: ((Int) -> Unit)? = null
    ) {
        val cleanHost = sanitizeTargetHost(targetHost)
        val hostHeader = if (cleanHost.contains(':') && !(cleanHost.startsWith('[') && cleanHost.endsWith(']'))) {
            "[$cleanHost]:$targetPort"
        } else {
            "$cleanHost:$targetPort"
        }
        val headBytes = "CONNECT $hostHeader HTTP/1.1\r\nHost: $hostHeader\r\n".toByteArray(Charsets.US_ASCII)
        val tailBytes = "Proxy-Connection: Keep-Alive\r\n\r\n".toByteArray(Charsets.US_ASCII)
        if (proxy.username.isNotEmpty() || proxy.password.isNotEmpty()) {
            val uBytes = proxy.username.toByteArray(Charsets.UTF_8)
            val pBytes = proxy.password.toByteArray(Charsets.UTF_8)
            val rawCreds = ByteArray(uBytes.size + 1 + pBytes.size)
            var b64Creds: ByteArray? = null
            var reqBytes: ByteArray? = null
            try {
                System.arraycopy(uBytes, 0, rawCreds, 0, uBytes.size)
                rawCreds[uBytes.size] = ':'.code.toByte()
                System.arraycopy(pBytes, 0, rawCreds, uBytes.size + 1, pBytes.size)
                b64Creds = Base64.getEncoder().encode(rawCreds)
                val authPrefix = "Proxy-Authorization: Basic ".toByteArray(Charsets.US_ASCII)
                val crlf = "\r\n".toByteArray(Charsets.US_ASCII)
                reqBytes = ByteArray(headBytes.size + authPrefix.size + b64Creds.size + crlf.size + tailBytes.size)
                var pos = 0
                System.arraycopy(headBytes, 0, reqBytes, pos, headBytes.size); pos += headBytes.size
                System.arraycopy(authPrefix, 0, reqBytes, pos, authPrefix.size); pos += authPrefix.size
                System.arraycopy(b64Creds, 0, reqBytes, pos, b64Creds.size); pos += b64Creds.size
                System.arraycopy(crlf, 0, reqBytes, pos, crlf.size); pos += crlf.size
                System.arraycopy(tailBytes, 0, reqBytes, pos, tailBytes.size)
                out.write(reqBytes)
                out.flush()
            } finally {
                CryptoUtils.zero(uBytes)
                CryptoUtils.zero(pBytes)
                CryptoUtils.zero(rawCreds)
                CryptoUtils.zero(b64Creds)
                CryptoUtils.zero(reqBytes)
            }
        } else {
            val reqBytes = ByteArray(headBytes.size + tailBytes.size)
            System.arraycopy(headBytes, 0, reqBytes, 0, headBytes.size)
            System.arraycopy(tailBytes, 0, reqBytes, headBytes.size, tailBytes.size)
            out.write(reqBytes)
            out.flush()
        }

        var totalBytes = 0
        val (statusLine, statusBytes) = readAsciiLine(
            input = input,
            maxBytes = MAX_HTTP_HEADER_BYTES,
            deadlineNs = deadlineNs,
            setSoTimeout = setSoTimeout
        )
        totalBytes += statusBytes
        if (!HTTP_OK_RE.matches(statusLine)) {
            throw IOException("HTTP 代理连接失败: $statusLine")
        }

        var headerLines = 0
        while (true) {
            val remainingBytes = MAX_HTTP_HEADER_BYTES - totalBytes
            val (line, lineBytes) = readAsciiLine(
                input = input,
                maxBytes = remainingBytes,
                deadlineNs = deadlineNs,
                setSoTimeout = setSoTimeout
            )
            totalBytes += lineBytes
            if (line.isEmpty()) break
            headerLines++
            if (headerLines > MAX_HTTP_HEADER_LINES) {
                throw IOException("HTTP 代理响应头行数超过上限 ($MAX_HTTP_HEADER_LINES)")
            }
        }
    }

    internal fun buildSocks5ConnectRequest(targetHost: String, targetPort: Int): ByteArray {
        val cleanHost = sanitizeTargetHost(targetHost).removeSurrounding("[", "]")
        val ipv4 = parseIpv4Bytes(cleanHost)
        if (ipv4 != null) {
            val req = ByteArray(10)
            req[0] = 0x05; req[1] = 0x01; req[2] = 0x00; req[3] = 0x01
            System.arraycopy(ipv4, 0, req, 4, 4)
            req[8] = ((targetPort ushr 8) and 0xFF).toByte()
            req[9] = (targetPort and 0xFF).toByte()
            return req
        }
        val ipv6 = parseIpv6Bytes(cleanHost)
        if (ipv6 != null) {
            val req = ByteArray(22)
            req[0] = 0x05; req[1] = 0x01; req[2] = 0x00; req[3] = 0x04
            System.arraycopy(ipv6, 0, req, 4, 16)
            req[20] = ((targetPort ushr 8) and 0xFF).toByte()
            req[21] = (targetPort and 0xFF).toByte()
            return req
        }
        val hostBytes = cleanHost.toByteArray(Charsets.UTF_8)
        if (hostBytes.size > 255) throw IOException("目标主机名过长")
        val req = ByteArray(7 + hostBytes.size)
        req[0] = 0x05; req[1] = 0x01; req[2] = 0x00; req[3] = 0x03; req[4] = hostBytes.size.toByte()
        System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
        req[5 + hostBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
        req[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
        return req
    }

    internal fun parseIpv4Bytes(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val p = parts[i]
            if (p.isEmpty() || p.length > 3) return null
            if (p.length > 1 && p[0] == '0') return null
            var v = 0
            for (ch in p) {
                if (ch !in '0'..'9') return null
                v = v * 10 + (ch - '0')
            }
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    internal fun parseIpv6Bytes(host: String): ByteArray? {
        val s = host.trim().removeSurrounding("[", "]")
        if (s.isEmpty() || ':' !in s || '%' in s) return null
        val doubleColonIdx = s.indexOf("::")
        val leftGroups: List<Int>
        val rightGroups: List<Int>
        if (doubleColonIdx >= 0) {
            if (s.indexOf("::", doubleColonIdx + 2) >= 0) return null
            val leftPart = s.substring(0, doubleColonIdx)
            val rightPart = s.substring(doubleColonIdx + 2)
            leftGroups = if (leftPart.isEmpty()) emptyList() else parseIpv6GroupList(leftPart, allowTrailingIpv4 = false) ?: return null
            rightGroups = if (rightPart.isEmpty()) emptyList() else parseIpv6GroupList(rightPart, allowTrailingIpv4 = true) ?: return null
            if (leftGroups.size + rightGroups.size >= 8) return null
        } else {
            leftGroups = parseIpv6GroupList(s, allowTrailingIpv4 = true) ?: return null
            rightGroups = emptyList()
            if (leftGroups.size != 8) return null
        }
        val missing = 8 - leftGroups.size - rightGroups.size
        val out = ByteArray(16)
        var pos = 0
        for (g in leftGroups) {
            out[pos++] = ((g ushr 8) and 0xFF).toByte()
            out[pos++] = (g and 0xFF).toByte()
        }
        pos += missing * 2
        for (g in rightGroups) {
            out[pos++] = ((g ushr 8) and 0xFF).toByte()
            out[pos++] = (g and 0xFF).toByte()
        }
        return out
    }

    private fun parseIpv6GroupList(part: String, allowTrailingIpv4: Boolean): List<Int>? {
        val tokens = part.split(':')
        val groups = ArrayList<Int>(tokens.size + 1)
        for (idx in tokens.indices) {
            val tok = tokens[idx]
            if (tok.isEmpty()) return null
            if ('.' in tok) {
                if (!allowTrailingIpv4 || idx != tokens.lastIndex) return null
                val v4 = parseIpv4Bytes(tok) ?: return null
                groups.add(((v4[0].toInt() and 0xFF) shl 8) or (v4[1].toInt() and 0xFF))
                groups.add(((v4[2].toInt() and 0xFF) shl 8) or (v4[3].toInt() and 0xFF))
            } else {
                if (tok.length > 4) return null
                var v = 0
                for (ch in tok) {
                    val d = when (ch) {
                        in '0'..'9' -> ch - '0'
                        in 'a'..'f' -> ch - 'a' + 10
                        in 'A'..'F' -> ch - 'A' + 10
                        else -> return null
                    }
                    v = (v shl 4) or d
                }
                groups.add(v)
            }
        }
        return groups
    }

    private fun sanitizeTargetHost(targetHost: String): String {
        val trimmed = targetHost.trim()
        if (trimmed.isEmpty() || trimmed.any { it == '\r' || it == '\n' || it.isWhitespace() || it.code < 0x20 }) {
            throw IOException("无效的目标主机名")
        }
        return trimmed
    }

    private fun applyDeadline(deadlineNs: Long, setSoTimeout: ((Int) -> Unit)?) {
        if (deadlineNs <= 0L) return
        val remNs = deadlineNs - System.nanoTime()
        if (remNs <= 0L) throw SocketTimeoutException("代理握手超时")
        val remMs = ((remNs + 999_999L) / 1_000_000L)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
            .coerceAtLeast(1)
        setSoTimeout?.invoke(remMs)
    }

    private fun readExact(
        input: InputStream,
        len: Int,
        deadlineNs: Long,
        setSoTimeout: ((Int) -> Unit)?
    ): ByteArray {
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            applyDeadline(deadlineNs, setSoTimeout)
            val n = input.read(buf, off, len - off)
            if (n < 0) throw IOException("代理连接意外关闭")
            off += n
        }
        return buf
    }

    private fun readAsciiLine(
        input: InputStream,
        maxBytes: Int,
        deadlineNs: Long,
        setSoTimeout: ((Int) -> Unit)?
    ): Pair<String, Int> {
        val sb = StringBuilder()
        var bytesRead = 0
        while (true) {
            if (bytesRead >= maxBytes) {
                throw IOException("HTTP 代理响应头超过 32 KiB 上限")
            }
            applyDeadline(deadlineNs, setSoTimeout)
            val b = input.read()
            if (b < 0) throw IOException("HTTP 代理提前断开")
            bytesRead++
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                if (sb.length >= MAX_SINGLE_HEADER_LINE_CHARS) {
                    throw IOException("HTTP 代理响应头单行超过限制")
                }
                sb.append(b.toChar())
            }
        }
        return sb.toString() to bytesRead
    }
}
