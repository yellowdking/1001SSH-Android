package com.gravityssh.app.ssh

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPException

internal object SftpDeleteOps {

    suspend fun deleteFastOrRecursive(sessionManager: SshSessionManager, sessionId: String, target: String) {
        val fastOk = try {
            deleteViaSshFastPath(sessionManager, sessionId, target)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (fastOk) return
        sessionManager.withSftp(sessionId) { sftp ->
            deleteRecursiveSftp(sftp, target)
        }
    }

    private suspend fun deleteViaSshFastPath(sessionManager: SshSessionManager, sessionId: String, target: String): Boolean {
        if (!sessionManager.sshMatchesSftpRoot(sessionId)) return false
        val client = sessionManager.requireClient(sessionId)
        val q = SshPathUtils.shellQuote(target)
        val cmd = "sh -c 'if [ -e \"${'$'}1\" ] || [ -L \"${'$'}1\" ]; then rm -rf -- \"${'$'}1\" && [ ! -e \"${'$'}1\" ] && [ ! -L \"${'$'}1\" ]; else exit 44; fi' _ $q"
        val res = SshExecHelper.execCommand(client, cmd, timeoutSec = 20L)
        return res.exitCode == 0
    }

    internal suspend fun deleteRecursiveSftp(sftp: SFTPClient, target: String) {
        currentCoroutineContext().ensureActive()
        val attrs = try {
            sftp.lstat(target)
        } catch (e: SFTPException) {
            if (e.statusCode == Response.StatusCode.NO_SUCH_FILE) return
            throw e
        }
        if (attrs.type == FileMode.Type.DIRECTORY) {
            runCatching { sftp.chmod(target, 0x1ED) }
            val children = try {
                sftp.ls(target)
            } catch (e: SFTPException) {
                if (e.statusCode == Response.StatusCode.NO_SUCH_FILE) return
                throw e
            }
            for (child in children) {
                if (child.name != "." && child.name != "..") {
                    deleteRecursiveSftp(sftp, child.path)
                }
            }
            try {
                sftp.rmdir(target)
            } catch (e: SFTPException) {
                if (e.statusCode != Response.StatusCode.NO_SUCH_FILE) throw e
            }
        } else {
            try {
                sftp.rm(target)
            } catch (e: SFTPException) {
                if (e.statusCode != Response.StatusCode.NO_SUCH_FILE) throw e
            }
        }
    }
}
