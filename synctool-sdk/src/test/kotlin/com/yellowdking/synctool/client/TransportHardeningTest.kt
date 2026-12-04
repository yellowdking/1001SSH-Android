package com.yellowdking.synctool.client

import com.yellowdking.synctool.crypto.KeysAndAuth
import com.yellowdking.synctool.envelope.ErrorCode
import com.yellowdking.synctool.envelope.ManifestCodec
import com.yellowdking.synctool.envelope.MemoryKeyStore
import com.yellowdking.synctool.envelope.RelayProfile
import com.yellowdking.synctool.envelope.SyncError
import com.yellowdking.synctool.envelope.TlsMode
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TransportHardeningTest {

    @Test
    fun testClientAgentHeaderAndInternalVsSharedOkHttpLifecycle(): Unit {
        assertEquals("synctool-kotlin/1.0", SyncTransport.CLIENT_AGENT_HEADER)

        val internalProfile = RelayProfile(
            endpoint = "https://relay.example.com:443",
            accessKey = "A".repeat(43),
            tlsMode = TlsMode.SYSTEM_CA,
            spkiPin = "",
        )
        val ownedTransport = SyncTransport(internalProfile)
        // Must NOT use OpenJDK's stub HttpsURLConnection.getDefaultHostnameVerifier() in system_ca mode
        assertNotSame(HttpsURLConnection.getDefaultHostnameVerifier(), ownedTransport.httpClient.hostnameVerifier)
        assertFalse(ownedTransport.httpClient.followRedirects)
        assertFalse(ownedTransport.httpClient.followSslRedirects)
        ownedTransport.close()
        assertTrue(ownedTransport.httpClient.dispatcher.executorService.isShutdown)

        // Caller-supplied shared OkHttpClient must NOT have its dispatcher or pool shut down on close()
        val sharedClient = OkHttpClient()
        try {
            val sharedTransport = SyncTransport(internalProfile, sharedHttpClient = sharedClient)
            sharedTransport.close()
            assertFalse(sharedClient.dispatcher.executorService.isShutdown)
        } finally {
            sharedClient.dispatcher.executorService.shutdown()
            sharedClient.connectionPool.evictAll()
        }
    }

    @Test
    fun testClockSkew365DayBoundAndMailbox404ScopeSelfHeal(): Unit = runBlocking {
        val accessKey = "TEST-KEY-0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val putCount = AtomicInteger(0)
        val itemsCount = AtomicInteger(0)
        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = Thread({
            while (!server.isClosed) {
                val sock = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                Thread({
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))
                        val reqLine = reader.readLine() ?: return@use
                        var contentLen = 0
                        while (true) {
                            val h = reader.readLine() ?: break
                            if (h.isEmpty()) break
                            if (h.lowercase().startsWith("content-length:")) {
                                contentLen = h.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        if (contentLen > 0) {
                            val buf = CharArray(contentLen)
                            var read = 0
                            while (read < contentLen) {
                                val r = reader.read(buf, read, contentLen - read)
                                if (r < 0) break
                                read += r
                            }
                        }
                        val path = reqLine.split(" ").getOrNull(1).orEmpty()
                        val nowSec = System.currentTimeMillis() / 1000L
                        val (status, body) = when {
                            path == "/v1/ping" -> {
                                // First request will have large skew; return 409 ERR_CLOCK_SKEW with server_unix if header X-Sync-TS is far off
                                val bodyStr = """{"proto_v":1,"server_ts":$nowSec,"profile":"standard","spool_backend":"memory"}"""
                                200 to bodyStr
                            }
                            path.startsWith("/v1/mailboxes/") && reqLine.startsWith("PUT ") -> {
                                putCount.incrementAndGet()
                                200 to """{"mailbox_id":"mb","registered":true,"deposit_token_count":0}"""
                            }
                            path.endsWith("/items") -> {
                                val n = itemsCount.incrementAndGet()
                                if (n == 1) {
                                    404 to """{"error":"ERR_NOT_FOUND","message":"mailbox missing","retryable":false,"scope":"mailbox"}"""
                                } else if (n == 2) {
                                    200 to """{"items":[]}"""
                                } else {
                                    // Non-mailbox 404 (scope="item") must NOT trigger syncMailbox self-healing!
                                    404 to """{"error":"ERR_NOT_FOUND","message":"item missing","retryable":false,"scope":"item"}"""
                                }
                            }
                            else -> 404 to """{"error":"ERR_NOT_FOUND","message":"unknown","retryable":false}"""
                        }
                        val resp = "HTTP/1.1 $status OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray(StandardCharsets.UTF_8).size}\r\nConnection: close\r\n\r\n$body"
                        s.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
                        s.getOutputStream().flush()
                    }
                }, "mock-req").apply { isDaemon = true }.start()
            }
        }, "mock-srv").apply { isDaemon = true }.start()

        try {
            val profile = RelayProfile(
                endpoint = "http://127.0.0.1:$port",
                accessKey = accessKey,
                spkiPin = "",
            )
            // 1. Verify ±365-day clock skew calibration works beyond 1 day (e.g. 10 days)
            SyncTransport(profile).use { tr ->
                val nowSec = System.currentTimeMillis() / 1000L
                val tenDays = 10L * 86_400L
                val err = SyncTransport.decodeWireError(
                    409,
                    okhttp3.Headers.headersOf(),
                    """{"error":"ERR_CLOCK_SKEW","retryable":true,"server_unix":${nowSec + tenDays}}""".toByteArray(),
                )
                assertEquals(ErrorCode.ERR_CLOCK_SKEW, err.code)
                tr.setClockOffsetSec(tenDays)
                assertEquals(tenDays, tr.getClockOffsetSec())
                tr.setClockOffsetSec(400L * 86_400L)
                assertEquals(365L * 86_400L, tr.getClockOffsetSec())
            }

            // 2. Verify 404 scope="mailbox" triggers syncMailbox (PUT) while scope="item" does NOT!
            SyncClient(SyncClientConfig(relay = profile, keyStore = MemoryKeyStore())).use { client ->
                val list = client.listInbox()
                assertTrue(list.isEmpty())
                assertEquals(1, putCount.get())

                try {
                    client.listInbox()
                    fail("Expected non-mailbox 404 to propagate without self-healing")
                } catch (se: SyncError) {
                    assertEquals(ErrorCode.ERR_NOT_FOUND, se.code)
                }
                assertEquals("Non-mailbox 404 must not trigger syncMailbox", 1, putCount.get())
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun testCoroutineCancellationDuringInFlightHttpClosesCleanly(): Unit = runBlocking {
        val accessKey = "TEST-KEY-0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val reqArrived = CountDownLatch(1)
        val server = ServerSocket(0)
        val port = server.localPort
        Thread({
            while (!server.isClosed) {
                val sock = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                Thread({
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        reqArrived.countDown()
                        // Hold response briefly, then send headers+body to test cancellation race
                        Thread.sleep(150)
                        runCatching {
                            val body = """{"proto_v":1,"server_ts":1764246000}"""
                            val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                            s.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
                            s.getOutputStream().flush()
                        }
                    }
                }, "slow-req").apply { isDaemon = true }.start()
            }
        }, "slow-srv").apply { isDaemon = true }.start()

        try {
            val tr = SyncTransport(RelayProfile(endpoint = "http://127.0.0.1:$port", accessKey = accessKey, spkiPin = ""))
            val job = async(Dispatchers.IO) {
                tr.doControl("GET", "/v1/ping")
            }
            assertTrue(reqArrived.await(5, TimeUnit.SECONDS))
            job.cancel()
            try {
                job.await()
                fail("Expected CancellationException")
            } catch (_: CancellationException) {
            }
            delay(200)
            tr.close()
            assertTrue(tr.httpClient.dispatcher.executorService.isShutdown)
        } finally {
            server.close()
        }
    }

    @Test
    fun testRelayCapsSpoolEphemeralWrapDeserialization(): Unit {
        val v050CapsJson = """
            {
              "cert_expires_at": 1858918926,
              "cert_rotate_recommended": false,
              "crypto_block_bytes": 65552,
              "crypto_plaintext_block_bytes": 65536,
              "features": [
                "pipe_v1",
                "sse_events",
                "long_poll",
                "clock_skew_sync",
                "mailbox_rebind_merge",
                "spool_v1",
                "spool_ephemeral_wrap"
              ],
              "max_proto_v": 1,
              "min_proto_v": 1,
              "profile": "standard",
              "proto_v": 1,
              "server_ts": 1796123354,
              "server_version": "v0.5.0",
              "spool": {
                "backend": "disk",
                "default_ttl_sec": 86400,
                "enabled": true,
                "max_deposit_tokens_per_mailbox": 16,
                "max_downloads_per_chunk": 5,
                "max_item_bytes": 104857600,
                "max_items_per_mailbox": 64,
                "max_mailbox_bytes": 268435456,
                "max_manifest_downloads": 16,
                "max_total_bytes": 536870912,
                "max_ttl_sec": 259200,
                "uncommitted_ttl_sec": 1800
              },
              "spool_ephemeral_wrap": true,
              "streaming": {
                "blocks_per_chunk": 16,
                "enabled": true,
                "max_parallel_chunks": 3,
                "max_transport_chunk_bytes": 1048832,
                "recommended_parallel_chunks": 1,
                "rendezvous_timeout_sec": 30,
                "room_ttl_max_sec": 600
              }
            }
        """.trimIndent()

        val parsedV050 = ManifestCodec.json.decodeFromString(RelayCaps.serializer(), v050CapsJson)
        assertEquals("v0.5.0", parsedV050.serverVersion)
        assertTrue(parsedV050.spoolEphemeralWrap)
        assertTrue(parsedV050.features.contains("spool_ephemeral_wrap"))
        assertTrue(parsedV050.spool.enabled)
        assertEquals("disk", parsedV050.spool.backend)

        val legacyCapsJson = """{"proto_v":1,"server_version":"v0.4.0","profile":"standard"}"""
        val parsedLegacy = ManifestCodec.json.decodeFromString(RelayCaps.serializer(), legacyCapsJson)
        assertFalse(parsedLegacy.spoolEphemeralWrap)
    }
}
