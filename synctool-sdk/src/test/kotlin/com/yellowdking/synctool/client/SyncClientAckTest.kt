package com.yellowdking.synctool.client

import com.sun.net.httpserver.HttpServer
import com.yellowdking.synctool.envelope.CachedManifestEntry
import com.yellowdking.synctool.envelope.ErrorCode
import com.yellowdking.synctool.envelope.Manifest
import com.yellowdking.synctool.envelope.MemoryKeyStore
import com.yellowdking.synctool.envelope.RelayProfile
import com.yellowdking.synctool.envelope.SenderInfo
import com.yellowdking.synctool.envelope.SyncError
import com.yellowdking.synctool.envelope.TlsMode
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SyncClientAckTest {

    @Test
    fun ackItemMarksSeenMsgIdAndDeletesCacheStrictlyAfterAckSuccessOrNotFound(): Unit = runBlocking {
        val ackBehavior = AtomicInteger(0) // 0=503 fail, 1=200 ok, 2=404 ERR_NOT_FOUND
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val body = ex.requestBody.readBytes()
            val path = ex.requestURI.path
            if (path.endsWith("/ack")) {
                when (ackBehavior.get()) {
                    0 -> {
                        val errJson = """{"error":"ERR_RELAY_UNREACHABLE","message":"temporary spool failure","retryable":false}"""
                            .toByteArray(StandardCharsets.UTF_8)
                        ex.responseHeaders.add("Content-Type", "application/json")
                        ex.sendResponseHeaders(503, errJson.size.toLong())
                        ex.responseBody.use { it.write(errJson) }
                    }
                    1 -> {
                        val okJson = """{"ok":true}""".toByteArray(StandardCharsets.UTF_8)
                        ex.responseHeaders.add("Content-Type", "application/json")
                        ex.sendResponseHeaders(200, okJson.size.toLong())
                        ex.responseBody.use { it.write(okJson) }
                    }
                    else -> {
                        val notFoundJson = """{"error":"ERR_NOT_FOUND","message":"already burned"}"""
                            .toByteArray(StandardCharsets.UTF_8)
                        ex.responseHeaders.add("Content-Type", "application/json")
                        ex.sendResponseHeaders(404, notFoundJson.size.toLong())
                        ex.responseBody.use { it.write(notFoundJson) }
                    }
                }
            } else {
                val empty = """{"ok":true,"body_len":${body.size}}""".toByteArray(StandardCharsets.UTF_8)
                ex.sendResponseHeaders(200, empty.size.toLong())
                ex.responseBody.use { it.write(empty) }
            }
        }
        server.start()

        try {
            val ks = MemoryKeyStore()
            val profile = RelayProfile(
                relayId = "0".repeat(32),
                endpoint = "http://127.0.0.1:${server.address.port}",
                accessKey = "A".repeat(43),
                tlsMode = TlsMode.SYSTEM_CA,
                legacySpkiSha256 = "",
            )
            val client = SyncClient(
                SyncClientConfig(
                    relay = profile,
                    keyStore = ks,
                    appId = "com.yellowdking.gravityssh",
                    deviceLabel = "AckTest",
                    platform = "jvm",
                )
            )

            try {
                val itemId1 = "itm_fail_then_ok"
                val msgId1 = "1".repeat(32)
                ks.putCachedManifest(
                    CachedManifestEntry(
                        itemId = itemId1,
                        cachedAt = 1_760_000_000L,
                        expiresAt = 1_760_086_400L,
                        manifestSha256 = "a".repeat(64),
                        manifest = Manifest(
                            msgId = msgId1,
                            appId = "com.yellowdking.gravityssh",
                            schema = "gravityssh.vault.v1",
                            createdAt = 1_760_000_000L,
                            sender = SenderInfo(deviceId = "2".repeat(32), label = "Peer", platform = "windows"),
                        ),
                    )
                )

                // 1. Transient /ack failure must NOT mark msgId seen or delete cached manifest
                ackBehavior.set(0)
                try {
                    client.ackItem(itemId1)
                    fail("Expected ackItem to fail on 503")
                } catch (se: SyncError) {
                    assertEquals(ErrorCode.ERR_RELAY_UNREACHABLE, se.code)
                }
                assertFalse("msgId must NOT be marked seen before /ack succeeds", ks.hasSeenMsgId(msgId1))
                assertNotNull("cached manifest must be retained on failed /ack", ks.getCachedManifest(itemId1))

                // 2. Retry succeeds -> marks msgId seen via getCachedManifest fallback and deletes cache
                ackBehavior.set(1)
                client.ackItem(itemId1)
                assertTrue("msgId must be marked seen after /ack 200", ks.hasSeenMsgId(msgId1))
                assertNull("cached manifest must be deleted after /ack 200", ks.getCachedManifest(itemId1))

                // 3. Idempotent JSON ERR_NOT_FOUND on already-burned item also marks seen and deletes cache
                val itemId2 = "itm_already_burned"
                val msgId2 = "3".repeat(32)
                ks.putCachedManifest(
                    CachedManifestEntry(
                        itemId = itemId2,
                        cachedAt = 1_760_000_010L,
                        expiresAt = 1_760_086_410L,
                        manifestSha256 = "b".repeat(64),
                        manifest = Manifest(
                            msgId = msgId2,
                            appId = "com.yellowdking.gravityssh",
                            schema = "gravityssh.vault.v1",
                            createdAt = 1_760_000_010L,
                            sender = SenderInfo(deviceId = "2".repeat(32), label = "Peer", platform = "windows"),
                        ),
                    )
                )
                ackBehavior.set(2)
                client.ackItem(itemId2)
                assertTrue("msgId must be marked seen after JSON ERR_NOT_FOUND", ks.hasSeenMsgId(msgId2))
                assertNull("cached manifest must be deleted after JSON ERR_NOT_FOUND", ks.getCachedManifest(itemId2))
            } finally {
                client.close()
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun syncMailboxPropagatesCancellationDuringPendingTokenDelete(): Unit = runBlocking {
        val deleteEntered = CompletableDeferred<Unit>()
        val httpPool = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = httpPool
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            ex.requestBody.readBytes()
            if (ex.requestMethod == "DELETE" && path.contains("/deposit-tokens/")) {
                deleteEntered.complete(Unit)
                try {
                    Thread.sleep(5_000L)
                } catch (_: InterruptedException) {
                }
                val err = """{"error":"ERR_RELAY_UNREACHABLE","message":"interrupted"}""".toByteArray(StandardCharsets.UTF_8)
                runCatching {
                    ex.sendResponseHeaders(503, err.size.toLong())
                    ex.responseBody.use { it.write(err) }
                }
            } else if (ex.requestMethod == "PUT" && path.startsWith("/v1/mailboxes/")) {
                val mbId = path.substringAfter("/v1/mailboxes/").substringBefore("/")
                val ok = """{"mailbox_id":"$mbId","registered":true,"deposit_token_count":0}""".toByteArray(StandardCharsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            } else {
                val ok = """{"ok":true}""".toByteArray(StandardCharsets.UTF_8)
                ex.sendResponseHeaders(200, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            }
        }
        server.start()
        try {
            val ks = MemoryKeyStore()
            ks.addPendingTokenDelete("dt_cancel_check_01")
            val profile = RelayProfile(
                relayId = "0".repeat(32),
                endpoint = "http://127.0.0.1:${server.address.port}",
                accessKey = "A".repeat(43),
                tlsMode = TlsMode.SYSTEM_CA,
                legacySpkiSha256 = "",
            )
            val client = SyncClient(
                SyncClientConfig(
                    relay = profile,
                    keyStore = ks,
                    appId = "com.yellowdking.gravityssh",
                    deviceLabel = "CancelTest",
                    platform = "jvm",
                )
            )
            try {
                val job = async(Dispatchers.IO) { client.syncMailbox() }
                withTimeout(5_000L) { deleteEntered.await() }
                job.cancel(CancellationException("vault-locked"))
                val caught = withTimeout(5_000L) { runCatching { job.await() }.exceptionOrNull() }
                assertTrue("Expected CancellationException, got $caught", caught is CancellationException)
                assertEquals(listOf("dt_cancel_check_01"), ks.listPendingTokenDeletes())
            } finally {
                client.close()
            }
        } finally {
            server.stop(0)
            httpPool.shutdownNow()
        }
    }
}
