package com.yellowdking.synctool.client

import com.yellowdking.synctool.envelope.RelayProfile
import com.yellowdking.synctool.envelope.SyncUri
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume

internal class RelayTestHarness {
    var relayProcess: Process? = null
    var relayDataDir: File? = null
    var workDir: File? = null
    lateinit var relayUri: String
    lateinit var relayProfile: RelayProfile

    fun findFreePort(): Int {
        ServerSocket(0).use { sock ->
            return sock.localPort
        }
    }

    fun setUpRelay(): Unit = runBlocking {
        val binFile = resolveOrBuildRelayBinary()
        Assume.assumeTrue(
            "SYNCTOOL_RELAY_BIN / local Go synctool-relay unavailable; skipping live Go synctool-relay E2E test",
            binFile != null && binFile.isFile,
        )
        val relayExe = binFile!!

        val dataDir = Files.createTempDirectory("synctool-kt-relay-e2e-").toFile()
        val tempWork = Files.createTempDirectory("synctool-kt-work-e2e-").toFile()
        relayDataDir = dataDir
        workDir = tempWork

        val port = findFreePort()
        val listenAddr = "127.0.0.1:$port"

        val initProc = ProcessBuilder(
            relayExe.absolutePath,
            "init",
            "--public-host", "127.0.0.1",
            "--listen", listenAddr,
            "--profile", "standard",
            "--spool", "disk",
            "--tls", "selfsigned",
            "--data-dir", dataDir.absolutePath,
        ).redirectErrorStream(true).start()

        val initOut = initProc.inputStream.bufferedReader().readText()
        assertTrue("synctool-relay init timed out", initProc.waitFor(15, TimeUnit.SECONDS))
        assertEquals("synctool-relay init failed:\n$initOut", 0, initProc.exitValue())

        val uriMatch = Regex("""synctool://relay\?[^\s]+""").find(initOut)
            ?: throw IllegalStateException("Failed to extract synctool://relay URI from init output:\n$initOut")
        relayUri = uriMatch.value.trim()
        relayProfile = SyncUri.parseRelayUri(relayUri)

        val serveProc = ProcessBuilder(
            relayExe.absolutePath,
            "serve",
            "--public-host", "127.0.0.1",
            "--listen", listenAddr,
            "--profile", "standard",
            "--spool", "disk",
            "--spool-ephemeral-wrap",
            "--tls", "selfsigned",
            "--data-dir", dataDir.absolutePath,
        ).redirectErrorStream(true).start()
        relayProcess = serveProc

        Thread({
            runCatching {
                serveProc.inputStream.bufferedReader().forEachLine { /* drain logs */ }
            }
        }, "relay-stdout-drain").apply { isDaemon = true }.start()

        SyncClient(relayUri = relayUri, deviceLabel = "ReadyProbe").use { probe ->
            val deadline = System.currentTimeMillis() + 10_000L
            var ready = false
            while (System.currentTimeMillis() < deadline) {
                if (!serveProc.isAlive) {
                    fail("synctool-relay serve exited prematurely with code ${serveProc.exitValue()}")
                }
                try {
                    probe.ping()
                    ready = true
                    break
                } catch (_: Throwable) {
                    delay(100L)
                }
            }
            assertTrue("synctool-relay did not respond to ping within 10s", ready)
        }
        Unit
    }

    fun tearDownRelay(): Unit {
        relayProcess?.let { proc ->
            proc.destroy()
            if (!proc.waitFor(3, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                proc.waitFor(2, TimeUnit.SECONDS)
            }
        }
        relayProcess = null
        relayDataDir?.deleteRecursively()
        workDir?.deleteRecursively()
    }

    companion object {
        @Volatile
        private var cachedRelayBin: File? = null

        @Synchronized
        fun resolveOrBuildRelayBinary(): File? {
            val envBin = System.getenv("SYNCTOOL_RELAY_BIN")?.trim()
            if (!envBin.isNullOrEmpty()) {
                val f = File(envBin)
                assertTrue("SYNCTOOL_RELAY_BIN does not exist at ${f.absolutePath}", f.isFile)
                return f
            }

            cachedRelayBin?.takeIf { it.isFile }?.let { return it }

            val repoCandidates = listOfNotNull(
                System.getenv("SYNCTOOL_REPO_DIR")?.trim()?.takeIf { it.isNotEmpty() }?.let(::File),
                File("../synctool"),
                File("../../synctool"),
                File("C:/Users/me/.gemini/antigravity/scratch/synctool"),
            )
            val synctoolRepo = repoCandidates
                .mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
                .firstOrNull { File(it, "cmd/synctool-relay/main.go").isFile }
                ?: return null

            val goCandidates = listOfNotNull(
                System.getenv("GO_BIN")?.trim()?.takeIf { it.isNotEmpty() }?.let(::File),
                File("C:/Users/me/go/pkg/mod/golang.org/toolchain@v0.0.1-go1.26.0.windows-amd64/bin/go.exe"),
                File("C:/Users/me/AppData/Local/GravitySSHTools/go/bin/go.exe"),
            )
            val goExe = goCandidates.firstOrNull { it.isFile }?.absolutePath
                ?: runCatching {
                    val p = ProcessBuilder("go", "version").redirectErrorStream(true).start()
                    p.inputStream.bufferedReader().readText()
                    if (p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0) "go" else null
                }.getOrNull()
                ?: return null

            val outDir = Files.createTempDirectory("synctool-kt-relay-bin-").toFile()
            Runtime.getRuntime().addShutdownHook(Thread { runCatching { outDir.deleteRecursively() } })
            val isWin = System.getProperty("os.name").orEmpty().lowercase().contains("win")
            val outBin = File(outDir, if (isWin) "synctool-relay.exe" else "synctool-relay")

            return runCatching {
                val proc = ProcessBuilder(goExe, "build", "-o", outBin.absolutePath, "./cmd/synctool-relay")
                    .directory(synctoolRepo)
                    .redirectErrorStream(true)
                    .start()
                proc.inputStream.bufferedReader().readText()
                if (proc.waitFor(60, TimeUnit.SECONDS) && proc.exitValue() == 0 && outBin.isFile) {
                    cachedRelayBin = outBin
                    outBin
                } else {
                    outDir.deleteRecursively()
                    null
                }
            }.getOrElse {
                outDir.deleteRecursively()
                null
            }
        }
    }
}
