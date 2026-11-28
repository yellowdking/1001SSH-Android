package com.gravityssh.app.ssh

import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64

internal object SshHardeningScripts {

    private val WS_RE = Regex("\\s+")
    private val ALLOWED_KEY_ALGOS = setOf(
        "ssh-ed25519",
        "ssh-rsa",
        "ecdsa-sha2-nistp256",
        "ecdsa-sha2-nistp384",
        "ecdsa-sha2-nistp521",
        "sk-ssh-ed25519@openssh.com",
        "sk-ecdsa-sha2-nistp256@openssh.com"
    )
    private val secureRandom = SecureRandom()
    private const val HEX_CHARS = "0123456789abcdef"

    val APPLY_HARDENING_SCRIPT: String
        get() = SshHardeningDaemonScripts.APPLY_HARDENING_SCRIPT

    val ROLLBACK_HARDENING_SCRIPT: String
        get() = SshHardeningDaemonScripts.ROLLBACK_HARDENING_SCRIPT

    val CLEANUP_HARDENING_SCRIPT: String = """
exec </dev/null
TOKEN="${'$'}1"
case "${'$'}TOKEN" in ''|*[!0-9a-fA-F]*) exit 0 ;; esac
rm -rf -- "/etc/ssh/.gravityssh-bak.${'$'}{TOKEN}" 2>/dev/null || true
    """.trimIndent()

    fun generateBackupToken(): String {
        val raw = ByteArray(8)
        secureRandom.nextBytes(raw)
        val sb = StringBuilder(16)
        for (b in raw) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_CHARS[v ushr 4])
            sb.append(HEX_CHARS[v and 0x0F])
        }
        return sb.toString()
    }

    fun sanitizeAuthorizedPublicKey(rawPublicKey: String): String {
        if ('\u0000' in rawPublicKey) {
            throw IllegalArgumentException("公钥格式无效")
        }
        val trimmed = rawPublicKey.trim(' ', '\t', '\r', '\n')
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("公钥内容为空")
        }
        if (trimmed.any { it == '\r' || it == '\n' || it.code < 0x20 || it.code == 0x7F }) {
            throw IllegalArgumentException("公钥格式无效")
        }
        val parts = trimmed.split(WS_RE)
        if (parts.size < 2) {
            throw IllegalArgumentException("公钥格式无效")
        }
        val algo = parts[0]
        if (algo !in ALLOWED_KEY_ALGOS) {
            throw IllegalArgumentException("不支持的公钥算法或包含非法选项")
        }
        val wireBlob = try {
            Base64.getDecoder().decode(parts[1])
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("公钥 Base64 编码无效")
        }
        if (wireBlob.size !in 16..16384) {
            throw IllegalArgumentException("公钥长度异常")
        }
        val bb = ByteBuffer.wrap(wireBlob)
        val algoLen = bb.int
        if (algoLen <= 0 || algoLen > 64 || 4 + algoLen >= wireBlob.size) {
            throw IllegalArgumentException("公钥二进制结构无效")
        }
        val wireAlgo = String(wireBlob, 4, algoLen, Charsets.US_ASCII)
        if (wireAlgo != algo) {
            throw IllegalArgumentException("公钥头部算法不匹配")
        }
        val canonicalB64 = Base64.getEncoder().encodeToString(wireBlob)
        return "$algo $canonicalB64"
    }

    fun buildInstallAuthorizedKeyCommand(cleanPubKey: String): String =
        "env LC_ALL=C sh -c ${SshPathUtils.shellQuote(INSTALL_AUTHORIZED_KEY_SCRIPT)} _ ${SshPathUtils.shellQuote(cleanPubKey)}"

    fun buildRootWrapperCommand(
        rootScript: String,
        token: String,
        newPort: Int,
        targetUser: String,
        hasPassword: Boolean
    ): String {
        val qScript = SshPathUtils.shellQuote(rootScript)
        val qToken = SshPathUtils.shellQuote(token)
        val qPort = SshPathUtils.shellQuote(newPort.coerceAtLeast(0).toString())
        val qUser = SshPathUtils.shellQuote(targetUser.trim().ifBlank { "root" })
        val qHasPw = if (hasPassword) "1" else "0"
        return "env LC_ALL=C sh -c ${SshPathUtils.shellQuote(PRIVILEGE_WRAPPER_SCRIPT)} _ $qScript $qToken $qPort $qUser $qHasPw"
    }

    fun mapHardeningFailureMessage(res: ExecResult, newPort: Int): String {
        val detail = "${res.stderr}\n${res.stdout}"
        return when (res.exitCode) {
            31 -> "需要 root 或 sudo 权限"
            32 -> "需要 sudo 密码"
            41 -> "未找到 sshd 服务配置"
            43 -> "端口 $newPort 已被占用"
            44 -> "备份或写入 sshd 配置失败"
            45 -> "配置校验失败，已回滚"
            46 -> "配置生效校验失败，已回滚"
            47 -> "重启 SSH 服务失败，已回滚"
            else -> {
                val lower = detail.lowercase()
                when {
                    "sudoers" in lower || "not allowed to execute" in lower -> "需要 root 或 sudo 权限"
                    "sorry, try again" in lower || "incorrect password" in lower ||
                        "authentication failure" in lower || "sudo:" in lower -> "sudo 验证失败"
                    else -> res.stderr.trim().ifEmpty { res.stdout.trim() }.ifEmpty { "退出码 ${res.exitCode}" }
                }
            }
        }
    }

    internal val INSTALL_AUTHORIZED_KEY_SCRIPT = """
umask 077
h=$(cd ~ && pwd -P 2>/dev/null || printf '%s' "${'$'}HOME")
[ -n "${'$'}h" ] && [ "${'$'}h" != "/" ] && chmod go-w -- "${'$'}h" 2>/dev/null || true
d=~/.ssh
ak="${'$'}d/authorized_keys"
pub="${'$'}1"
mkdir -p -- "${'$'}d" && chmod 700 -- "${'$'}d" || exit 1
lockdir=""
if command -v flock >/dev/null 2>&1; then
  exec 9>"${'$'}d/.authorized_keys.gssh.lock"
  i=0
  while ! flock -n 9 2>/dev/null; do
    [ "${'$'}i" -ge 100 ] && { echo "无法获取写锁" >&2; exit 1; }
    if sleep 0.1 2>/dev/null; then i=$((i + 1)); else i=$((i + 10)); fi
  done
else
  lockdir="${'$'}d/.authorized_keys.gssh.lockdir"
  i=0
  while ! mkdir -- "${'$'}lockdir" 2>/dev/null; do
    [ "${'$'}i" -ge 100 ] && { echo "无法获取写锁" >&2; exit 1; }
    if sleep 0.1 2>/dev/null; then i=$((i + 1)); else i=$((i + 10)); fi
  done
fi
tmp="${'$'}d/.authorized_keys.gssh.tmp.${'$'}${'$'}"
trap 'rm -f -- "${'$'}tmp"; [ -n "${'$'}lockdir" ] && rmdir -- "${'$'}lockdir" 2>/dev/null || true' EXIT INT TERM HUP
if [ -f "${'$'}ak" ] && grep -qxF -- "${'$'}pub" "${'$'}ak" 2>/dev/null; then
  chmod 600 -- "${'$'}ak"
  command -v restorecon >/dev/null 2>&1 && restorecon -Rv -- "${'$'}d" >/dev/null 2>&1 || true
  exit 0
fi
if [ -f "${'$'}ak" ]; then
  cat -- "${'$'}ak" > "${'$'}tmp" || exit 1
  if [ -s "${'$'}tmp" ] && [ -n "$(tail -c 1 "${'$'}tmp" 2>/dev/null)" ]; then
    printf '\n' >> "${'$'}tmp" || exit 1
  fi
else
  : > "${'$'}tmp" || exit 1
fi
printf '%s\n' "${'$'}pub" >> "${'$'}tmp" || exit 1
chmod 600 -- "${'$'}tmp" && mv -f -- "${'$'}tmp" "${'$'}ak" || exit 1
command -v restorecon >/dev/null 2>&1 && restorecon -Rv -- "${'$'}d" >/dev/null 2>&1 || true
    """.trimIndent()

    private val PRIVILEGE_WRAPPER_SCRIPT = """
if [ "$(id -u)" -eq 0 ]; then
  exec sh -c "${'$'}1" _ "${'$'}2" "${'$'}3" "${'$'}4"
fi
if ! command -v sudo >/dev/null 2>&1; then
  echo "ERR_NO_SUDO" >&2; exit 31
fi
if sudo -n true </dev/null >/dev/null 2>&1; then
  exec sudo -n -- sh -c "${'$'}1" _ "${'$'}2" "${'$'}3" "${'$'}4"
fi
if [ "${'$'}5" != "1" ]; then
  echo "ERR_SUDO_PASS_REQUIRED" >&2; exit 32
fi
exec sudo -S -p "" -- sh -c "${'$'}1" _ "${'$'}2" "${'$'}3" "${'$'}4"
    """.trimIndent()
}
