package com.ssh1001.app.features.sftp

import com.ssh1001.app.FakeCoreBridgeClient
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.RpcResult
import com.ssh1001.app.core.TransferProgress
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class SftpStoreTest {
    private class FakeFiles(override val cacheDir: File) : SftpLocalFiles {
        var displayName: String? = "a.txt"
        var inputBytes: ByteArray? = "hello".toByteArray()
        val output = ByteArrayOutputStream()
        var openOutputFails = false
        val deletedDocs = mutableListOf<String>()

        override fun queryDisplayName(uri: String): String? = displayName
        override fun openInput(uri: String): InputStream? = inputBytes?.let { ByteArrayInputStream(it) }
        override fun openOutput(uri: String): OutputStream? = if (openOutputFails) null else output
        override fun deleteDocument(uri: String) {
            deletedDocs += uri
        }
    }

    private lateinit var cache: File
    private lateinit var files: FakeFiles
    private val core = FakeCoreBridgeClient()
    private val toaster = Toaster()

    @Before
    fun setUp() {
        cache = Files.createTempDirectory("sftpstore").toFile()
        files = FakeFiles(cache)
    }

    @After
    fun tearDown() {
        cache.deleteRecursively()
    }

    private fun TestScope.newStore(): SftpStore {
        val d = UnconfinedTestDispatcher(testScheduler)
        return SftpStore(core, backgroundScope + d, toaster, MutableStateFlow(emptyList()), files, d)
    }

    private fun TestScope.collectToasts(): MutableList<String> {
        val toasts = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { toaster.events.collect { toasts += it } }
        return toasts
    }

    @Test
    fun listFiltersHiddenEntries() = runTest(UnconfinedTestDispatcher()) {
        core.respond(
            "sftpList",
            """{"path":"/h","parent":"/","entries":[{"name":".x","path":"/h/.x"},{"name":"y","path":"/h/y"}]}"""
        )
        val store = newStore()
        assertEquals(listOf("y"), store.list("s1", "/h", false).getOrThrow().entries.map { it.name })
        assertEquals(2, store.list("s1", "/h", true).getOrThrow().entries.size)
        assertEquals("/h", core.callsOf("sftpList").first().payload["remotePath"]!!.jsonPrimitive.content)
    }

    @Test
    fun mkdirSendsPathAndBumpsTick() = runTest(UnconfinedTestDispatcher()) {
        core.respond("sftpMkdir")
        val store = newStore()
        var done: Result<Unit>? = null
        store.mkdir("s1", "/home/u/", "d") { done = it }
        assertTrue(done!!.isSuccess)
        assertEquals("/home/u/d", core.callsOf("sftpMkdir").single().payload["remotePath"]!!.jsonPrimitive.content)
        assertEquals(1, store.state.value.mutatedTick)
    }

    @Test
    fun failedOpToastsAndKeepsTick() = runTest(UnconfinedTestDispatcher()) {
        core.fail("sftpDelete", "拒绝")
        val toasts = collectToasts()
        val store = newStore()
        store.delete("s1", "/x")
        assertEquals(listOf("删除失败: 拒绝"), toasts)
        assertEquals(0, store.state.value.mutatedTick)
    }

    @Test
    fun uploadStagesTempFileAndCleansUp() = runTest(UnconfinedTestDispatcher()) {
        var seenContent: String? = null
        var seenName: String? = null
        core.respondWith("sftpUploadFiles") { payload ->
            val arr = com.ssh1001.app.core.CoreJson.json.parseToJsonElement(payload)
            val lp = (arr as kotlinx.serialization.json.JsonObject)["localPaths"]!!.jsonArray[0].jsonPrimitive.content
            val f = File(lp)
            seenName = f.name
            seenContent = f.readText()
            RpcResult(ok = true, data = JsonPrimitive(1))
        }
        val toasts = collectToasts()
        files.displayName = "../evil/a.txt"
        val store = newStore()
        store.startUploadFrom("s1", "/r", "content://x")
        assertEquals("a.txt", seenName)
        assertEquals("hello", seenContent)
        assertEquals(listOf("上传完成: a.txt"), toasts)
        assertEquals(1, store.state.value.mutatedTick)
        assertTrue(store.state.value.transfers.isEmpty())
        assertTrue(cache.listFiles().orEmpty().isEmpty())
        val call = core.callsOf("sftpUploadFiles").single().payload
        assertEquals("/r", call["remoteDir"]!!.jsonPrimitive.content)
    }

    @Test
    fun uploadFailureToastsAndCleansUp() = runTest(UnconfinedTestDispatcher()) {
        core.fail("sftpUploadFiles", "磁盘已满")
        val toasts = collectToasts()
        val store = newStore()
        store.startUploadFrom("s1", "/r", "content://x")
        assertEquals(listOf("上传失败: 磁盘已满"), toasts)
        assertEquals(0, store.state.value.mutatedTick)
        assertTrue(cache.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun downloadCopiesToOutputAndCleansTemp() = runTest(UnconfinedTestDispatcher()) {
        core.respondWith("sftpDownloadFile") { payload ->
            val o = com.ssh1001.app.core.CoreJson.json.parseToJsonElement(payload) as kotlinx.serialization.json.JsonObject
            File(o["localDestPath"]!!.jsonPrimitive.content).writeText("data")
            RpcResult(ok = true, data = JsonPrimitive("ok"))
        }
        val toasts = collectToasts()
        val store = newStore()
        store.startDownloadTo("s1", "/r/f.bin", "f.bin", false, "content://out")
        assertEquals("data", files.output.toString())
        assertEquals(listOf("下载完成: f.bin"), toasts)
        assertTrue(files.deletedDocs.isEmpty())
        assertTrue(cache.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun folderDownloadUsesArchiveRpc() = runTest(UnconfinedTestDispatcher()) {
        core.respondWith("sftpDownloadFolderArchive") { payload ->
            val o = com.ssh1001.app.core.CoreJson.json.parseToJsonElement(payload) as kotlinx.serialization.json.JsonObject
            File(o["localDestPath"]!!.jsonPrimitive.content).writeText("tgz")
            RpcResult(ok = true, data = JsonPrimitive("ok"))
        }
        val store = newStore()
        store.startDownloadTo("s1", "/r/dir", "dir.tar.gz", true, "content://out")
        assertEquals("tgz", files.output.toString())
        assertTrue(core.callsOf("sftpDownloadFile").isEmpty())
    }

    @Test
    fun downloadFailureDeletesPartialDocument() = runTest(UnconfinedTestDispatcher()) {
        core.fail("sftpDownloadFile", "无权限")
        val toasts = collectToasts()
        val store = newStore()
        store.startDownloadTo("s1", "/r/f.bin", "f.bin", false, "content://out")
        assertEquals(listOf("content://out"), files.deletedDocs)
        assertEquals(listOf("下载失败: 无权限"), toasts)
        assertTrue(cache.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun outputOpenFailureDeletesDocument() = runTest(UnconfinedTestDispatcher()) {
        core.respondWith("sftpDownloadFile") { payload ->
            val o = com.ssh1001.app.core.CoreJson.json.parseToJsonElement(payload) as kotlinx.serialization.json.JsonObject
            File(o["localDestPath"]!!.jsonPrimitive.content).writeText("data")
            RpcResult(ok = true, data = JsonPrimitive("ok"))
        }
        files.openOutputFails = true
        val toasts = collectToasts()
        val store = newStore()
        store.startDownloadTo("s1", "/r/f.bin", "f.bin", false, "content://out")
        assertEquals(listOf("content://out"), files.deletedDocs)
        assertEquals(listOf("下载失败: 无法写入目标文件"), toasts)
    }

    @Test
    fun progressEventIgnoredWithoutActiveTransfer() = runTest(UnconfinedTestDispatcher()) {
        val store = newStore()
        core.emit(CoreEvent.SftpProgress(TransferProgress(sessionId = "s1", percent = 50)))
        assertFalse(store.state.value.transfers.containsKey("s1"))
    }

    @Test
    fun pendingDownloadTargetIsConsumedOnce() = runTest(UnconfinedTestDispatcher()) {
        val store = newStore()
        store.setPendingDownloadTarget("s1", "/a", "a", true)
        assertEquals(PendingSftpDownload("/a", "a", true), store.consumePendingDownloadTarget("s1"))
        assertEquals(null, store.consumePendingDownloadTarget("s1"))
    }

    @Test
    fun vaultLockPurgesTempFiles() = runTest(UnconfinedTestDispatcher()) {
        val store = newStore()
        File(cache, "sftp-tmp-stale").mkdirs()
        File(cache, "other").mkdirs()
        store.onVaultLocked()
        assertFalse(File(cache, "sftp-tmp-stale").exists())
        assertTrue(File(cache, "other").exists())
    }

    @Test
    fun archiveNameSupport() {
        assertTrue(SftpArchiveOps.isSupportedArchiveName("A.TAR.GZ"))
        assertFalse(SftpArchiveOps.isSupportedArchiveName("a.txt"))
    }

    @Test
    fun transferToServerCallsPeerRpcAndReportsCompletion() = runTest(UnconfinedTestDispatcher()) {
        core.respond(
            "sftpTransferToServer",
            """{"filesTransferred":3,"bytesTransferred":1048576,"dstDir":"/tmp"}"""
        )
        val toasts = collectToasts()
        val store = newStore()
        var doneFiles = -1
        store.transferToServer(
            srcSessionId = "s1",
            srcPaths = listOf("/var/www/app.tar.gz"),
            dstServerId = "srv-2",
            dstDir = "/tmp"
        ) { res ->
            doneFiles = res.getOrThrow().filesTransferred
        }
        advanceUntilIdle()

        assertEquals(3, doneFiles)
        val payload = core.callsOf("sftpTransferToServer").single().payload
        assertEquals("s1", payload["srcSessionId"]!!.jsonPrimitive.content)
        assertEquals("srv-2", payload["dstServerId"]!!.jsonPrimitive.content)
        assertEquals("/tmp", payload["dstDir"]!!.jsonPrimitive.content)
        assertEquals(listOf("/var/www/app.tar.gz"), payload["srcPaths"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("跨机传输完成 (3)"), toasts)
    }

    @Test
    fun chmodCancelTransferPeerDoneAndOctalModeHelpers() = runTest(UnconfinedTestDispatcher()) {
        core.respond("sftpChmod")
        core.respond("sftpCancelTransfer", "true")
        val toasts = collectToasts()
        val store = newStore()

        var chmodOk = false
        store.chmod("s1", "/var/www/index.html", "644") { chmodOk = it.isSuccess }
        advanceUntilIdle()
        assertTrue(chmodOk)
        val chmodPayload = core.callsOf("sftpChmod").single().payload
        assertEquals("s1", chmodPayload["sessionId"]!!.jsonPrimitive.content)
        assertEquals("/var/www/index.html", chmodPayload["remotePath"]!!.jsonPrimitive.content)
        assertEquals("644", chmodPayload["modeOctal"]!!.jsonPrimitive.content)
        assertEquals(1, store.state.value.mutatedTick)
        assertTrue(toasts.contains("权限已修改"))

        store.cancelTransfer("s1")
        advanceUntilIdle()
        assertEquals("s1", core.callsOf("sftpCancelTransfer").single().payload["sessionId"]!!.jsonPrimitive.content)

        core.emit(CoreEvent.SftpPeerDone("s1", "/var/www"))
        advanceUntilIdle()
        assertEquals(2, store.state.value.mutatedTick)

        assertEquals("755", parseModeStringToOctal("drwxr-xr-x", isDir = true))
        assertEquals("644", parseModeStringToOctal("-rw-r--r--", isDir = false))
        assertEquals("600", parseModeStringToOctal("-rw-------", isDir = false))
        val srv = com.ssh1001.app.core.ServerView(id = "srv-2", defaultRemotePath = "/opt/app")
        assertEquals("/var/log", resolvePeerDefaultDstDir(srv, mapOf("srv-2" to "/var/log")))
        assertEquals("/opt/app", resolvePeerDefaultDstDir(srv, emptyMap()))
        assertEquals("/tmp", resolvePeerDefaultDstDir(srv.copy(defaultRemotePath = ""), emptyMap()))
    }

    @Test
    fun copyCutPasteClipboardDirectModeAndSelfConflict() = runTest(UnconfinedTestDispatcher()) {
        val toasts = collectToasts()
        val store = newStore()
        val dirEntry = com.ssh1001.app.core.SFTPFileEntry(name = "app", path = "/srv/app", isDir = true)

        store.copyEntry("s1", "srv-1", "VPS1", dirEntry)
        assertEquals(SftpClipboardMode.COPY, store.state.value.clipboard?.mode)

        // Same-server descendant paste must be rejected
        var conflictRes: Result<com.ssh1001.app.core.SFTPPeerTransferResult>? = null
        store.pasteInto("s1", "srv-1", "/srv/app/sub") { conflictRes = it }
        assertTrue(conflictRes!!.isFailure)
        assertTrue(core.callsOf("sftpTransferToServer").isEmpty())

        // Cross-VPS copy -> direct_push toast suffix
        core.respond(
            "sftpTransferToServer",
            """{"filesTransferred":2,"bytesTransferred":1024,"dstDir":"/opt","transferMode":"direct_push"}"""
        )
        store.pasteInto("s2", "srv-2", "/opt")
        advanceUntilIdle()
        assertEquals(SftpClipboardMode.COPY, store.state.value.clipboard?.mode)
        assertTrue(toasts.last().contains("已粘贴（直连）"))

        // Cross-VPS cut -> clears clipboard when moved=true and shows reverse direct suffix
        store.cutEntry("s1", "srv-1", "VPS1", dirEntry)
        core.respond(
            "sftpTransferToServer",
            """{"filesTransferred":2,"bytesTransferred":1024,"dstDir":"/opt","moved":true,"transferMode":"direct_pull"}"""
        )
        store.pasteInto("s2", "srv-2", "/opt")
        advanceUntilIdle()
        assertEquals(null, store.state.value.clipboard)
        val cutPayload = core.callsOf("sftpTransferToServer").last().payload
        assertEquals("srv-1", cutPayload["srcServerId"]!!.jsonPrimitive.content)
        assertEquals("true", cutPayload["deleteSource"]!!.jsonPrimitive.content)
        assertTrue(toasts.last().contains("已移动（反向直连）"))
    }
}
