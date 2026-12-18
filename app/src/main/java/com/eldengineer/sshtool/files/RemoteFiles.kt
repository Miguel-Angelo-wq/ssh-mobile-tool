package com.eldengineer.sshtool.files

import com.eldengineer.sshtool.ssh.ActiveSession
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.SFTPClient
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit

data class RemoteEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val isLink: Boolean,
    val size: Long,
    /** seconds since epoch */
    val mtime: Long,
)

class TransferCancelled : IOException("Cancelled")

/** SFTP + small exec helpers on one session's connection. Blocking: call from Dispatchers.IO. */
class RemoteFiles(private val session: ActiveSession) {

    private var sftp: SFTPClient? = null

    @Synchronized
    fun reset() {
        runCatching { sftp?.close() }
        sftp = null
    }

    @Synchronized
    private fun sftp(): SFTPClient {
        sftp?.let { return it }
        val c = session.client ?: throw IOException("Not connected")
        return c.newSFTPClient().also { sftp = it }
    }

    fun home(): String = sftp().canonicalize(".")

    fun canonical(path: String): String = sftp().canonicalize(path)

    fun list(path: String): List<RemoteEntry> {
        val s = sftp()
        return s.ls(path).map { r ->
            val a = r.attributes
            var isDir = a.type == FileMode.Type.DIRECTORY
            var size = a.size
            var mtime = a.mtime
            val isLink = a.type == FileMode.Type.SYMLINK
            if (isLink) {
                runCatching { s.stat(r.path) }.getOrNull()?.let { t ->
                    isDir = t.type == FileMode.Type.DIRECTORY
                    size = t.size
                    mtime = t.mtime
                }
            }
            RemoteEntry(r.name, r.path, isDir, isLink, size, mtime)
        }.sortedWith(compareBy<RemoteEntry>({ !it.isDir }, { it.name.lowercase() }))
    }

    data class Stat(val size: Long, val mtime: Long)

    fun stat(path: String): Stat? = runCatching { sftp().stat(path) }.getOrNull()?.let { Stat(it.size, it.mtime) }

    fun download(path: String, out: OutputStream, progress: (Long) -> Boolean) {
        sftp().open(path, EnumSet.of(OpenMode.READ)).use { f ->
            f.ReadAheadRemoteFileInputStream(16).use { input -> copy(input, out, progress) }
        }
    }

    /** Overwrites the remote file in place (keeps its owner and permissions). */
    fun upload(input: InputStream, path: String, progress: (Long) -> Boolean) {
        sftp().open(path, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC)).use { f ->
            f.RemoteFileOutputStream(0, 16).use { out -> copy(input, out, progress) }
        }
    }

    private fun copy(input: InputStream, out: OutputStream, progress: (Long) -> Boolean) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
            if (!progress(total)) throw TransferCancelled()
        }
        out.flush()
    }

    /**
     * The folder the terminal's shell is in right now: /proc/<pid>/cwd of the login shell, or of the
     * newest nested shell started from it (e.g. typing `bash`). Falls back to lsof (macOS/BSD).
     */
    fun shellCwd(): String? {
        val pid = session.shellPid ?: return null
        // Each candidate's folder is read the moment it is checked: a short-lived subshell (prompt hooks,
        // $(...)) may be gone a millisecond later, and it inherited its parent's folder anyway.
        val d = "${'$'}"
        val script = """
            p=$pid; d=${d}(readlink /proc/$pid/cwd 2>/dev/null)
            while c=${d}(pgrep -n -P "${d}p" 2>/dev/null) && [ -n "${d}c" ]; do
              case "${d}(cat /proc/${d}c/comm 2>/dev/null || ps -o comm= -p ${d}c 2>/dev/null)" in
                *bash|*zsh|sh|*dash|*fish|*ksh|ash|*csh|-*) n=${d}(readlink /proc/${d}c/cwd 2>/dev/null) && [ -n "${d}n" ] || break; p=${d}c; d=${d}n ;;
                *) break ;;
              esac
            done
            if [ -n "${d}d" ]; then echo "${d}d"; else lsof -a -p ${d}p -d cwd -Fn 2>/dev/null | cut -c2-; fi
        """.trimIndent()
        val out = exec("/bin/sh -c '$script'", 5) ?: return null
        return out.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("/") }
    }

    /** Runs a command on a separate channel (never touches the terminal) and returns stdout. */
    fun exec(command: String, timeoutSeconds: Long): String? {
        val c = session.client ?: return null
        return runCatching {
            c.startSession().use { s ->
                val cmd = s.exec(command)
                val text = cmd.inputStream.bufferedReader().readText()
                cmd.join(timeoutSeconds, TimeUnit.SECONDS)
                text
            }
        }.onFailure { android.util.Log.w("RemoteFiles", "exec failed", it) }.getOrNull()
    }
}
