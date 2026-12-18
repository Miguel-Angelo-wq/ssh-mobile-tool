package com.eldengineer.sshtool.files

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.eldengineer.sshtool.ssh.ActiveSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** A remote file copied to the phone so another app can open it. */
data class OpenedFile(
    val id: String,
    val remotePath: String,
    val name: String,
    val local: File,
    /** Remote size/mtime when downloaded (or last uploaded): detects changes made on the server meanwhile. */
    val remoteSize: Long,
    val remoteMtime: Long,
    /** Local size/mtime baseline: detects edits made by the other app. */
    val localMtime: Long,
    val localLength: Long,
    /** Edited on the phone and not uploaded yet. */
    val modified: Boolean = false,
    /** The user already answered the "upload?" question for the current edit. */
    val asked: Boolean = false,
    val uploadedOnce: Boolean = false,
) {
    fun changedOnDisk(): Boolean = local.exists() && (local.lastModified() != localMtime || local.length() != localLength)
}

class Transfer(val name: String, val total: Long, val upload: Boolean) {
    val done = MutableStateFlow(0L)

    @Volatile
    var cancelled = false
}

sealed class UploadResult {
    data object Ok : UploadResult()
    /** The server copy changed since it was downloaded; ask before overwriting. */
    data object RemoteChanged : UploadResult()
}

class FileManager(private val context: Context) {

    private val openRoot = File(context.cacheDir, "open")
    private val authority = "${context.packageName}.files"

    private val _transfer = MutableStateFlow<Transfer?>(null)
    val transfer: StateFlow<Transfer?> = _transfer.asStateFlow()

    fun wipeAllTemp() {
        openRoot.deleteRecursively()
    }

    /** Downloads [entry] into the private cache (open/<random>/<name>) and registers it in the session. */
    suspend fun fetchTemp(session: ActiveSession, entry: RemoteEntry): OpenedFile = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val dir = File(openRoot, id).apply { mkdirs() }
        val local = File(dir, safeName(entry.name))
        val t = Transfer(entry.name, entry.size, upload = false)
        _transfer.value = t
        try {
            local.outputStream().use { out ->
                session.remote.download(entry.path, out) { n -> t.done.value = n; !t.cancelled }
            }
        } catch (e: Throwable) {
            dir.deleteRecursively()
            throw e
        } finally {
            _transfer.value = null
        }
        val st = session.remote.stat(entry.path)
        val f = OpenedFile(
            id = id, remotePath = entry.path, name = entry.name, local = local,
            remoteSize = st?.size ?: entry.size, remoteMtime = st?.mtime ?: entry.mtime,
            localMtime = local.lastModified(), localLength = local.length(),
        )
        // Re-opening the same remote file replaces an older, unedited copy.
        val stale = session.openedFiles.value.filter { it.remotePath == entry.path && !it.modified && !it.changedOnDisk() }
        stale.forEach { it.local.parentFile?.deleteRecursively() }
        session.openedFiles.update { list -> list.filterNot { it in stale } + f }
        f
    }

    fun uri(f: OpenedFile): Uri = FileProvider.getUriForFile(context, authority, f.local)

    /** ACTION_VIEW (or ACTION_EDIT) with read+write grants, so editors can save back into our copy. */
    fun intent(f: OpenedFile, mime: String = mimeFor(f.name), edit: Boolean = false): Intent {
        val uri = uri(f)
        return Intent(if (edit) Intent.ACTION_EDIT else Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .putExtra(Intent.EXTRA_TITLE, f.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    /** Marks files edited by other apps; returns the ones the user was not asked about yet. */
    fun checkModified(session: ActiveSession): List<OpenedFile> {
        session.openedFiles.update { list ->
            list.map { f ->
                if (f.changedOnDisk() && !f.modified) f.copy(modified = true, asked = false) else f
            }
        }
        return session.openedFiles.value.filter { it.modified && !it.asked }
    }

    fun markAsked(session: ActiveSession, f: OpenedFile) {
        session.openedFiles.update { list -> list.map { if (it.id == f.id) it.copy(asked = true) else it } }
    }

    suspend fun upload(session: ActiveSession, f: OpenedFile, force: Boolean): UploadResult = withContext(Dispatchers.IO) {
        if (!force) {
            val st = session.remote.stat(f.remotePath)
            if (st != null && (st.size != f.remoteSize || st.mtime != f.remoteMtime)) return@withContext UploadResult.RemoteChanged
        }
        val t = Transfer(f.name, f.local.length(), upload = true)
        _transfer.value = t
        try {
            f.local.inputStream().use { input ->
                session.remote.upload(input, f.remotePath) { n -> t.done.value = n; !t.cancelled }
            }
        } finally {
            _transfer.value = null
        }
        val st = session.remote.stat(f.remotePath)
        session.openedFiles.update { list ->
            list.map {
                if (it.id != f.id) it else it.copy(
                    remoteSize = st?.size ?: f.local.length(), remoteMtime = st?.mtime ?: 0,
                    localMtime = f.local.lastModified(), localLength = f.local.length(),
                    modified = false, asked = false, uploadedOnce = true,
                )
            }
        }
        UploadResult.Ok
    }

    /** Deletes the phone copy. */
    fun discard(session: ActiveSession, f: OpenedFile) {
        f.local.parentFile?.deleteRecursively()
        session.openedFiles.update { list -> list.filterNot { it.id == f.id } }
    }

    fun discardAll(session: ActiveSession) {
        session.openedFiles.value.forEach { it.local.parentFile?.deleteRecursively() }
        session.openedFiles.value = emptyList()
    }

    fun cancelTransfer() {
        _transfer.value?.cancelled = true
    }

    /** Streams the remote file into Download/sshtool/. Returns the shown path. */
    suspend fun saveToDownloads(session: ActiveSession, entry: RemoteEntry): String = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, entry.name)
            put(MediaStore.Downloads.MIME_TYPE, mimeFor(entry.name))
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/sshtool")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Cannot create the file in Downloads")
        val t = Transfer(entry.name, entry.size, upload = false)
        _transfer.value = t
        try {
            resolver.openOutputStream(uri)!!.use { out ->
                session.remote.download(entry.path, out) { n -> t.done.value = n; !t.cancelled }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        } finally {
            _transfer.value = null
        }
        val name = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: entry.name
        "Download/sshtool/$name"
    }

    companion object {
        private val TEXT_EXTENSIONS = setOf(
            "txt", "log", "conf", "cfg", "ini", "env", "sh", "bash", "zsh", "py", "rb", "pl", "php", "js", "ts",
            "kt", "kts", "java", "c", "h", "cpp", "hpp", "cc", "rs", "go", "lua", "sql", "yml", "yaml", "toml",
            "md", "rst", "properties", "service", "timer", "socket", "gradle", "cmake", "mk", "diff", "patch",
            "json", "xml", "csv", "tsv", "html", "css", "srt", "vtt", "gitignore", "dockerfile",
        )

        fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

        fun mimeFor(name: String): String {
            val ext = extension(name)
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { mime ->
                // editors register for text/plain far more often than for text/x-<language>
                return if (mime.startsWith("text/x-") || mime == "application/x-sh") "text/plain" else mime
            }
            return if (ext.isEmpty() || ext in TEXT_EXTENSIONS || name.startsWith(".")) "text/plain"
            else "application/octet-stream"
        }

        private fun safeName(name: String) = name.replace('/', '_').ifBlank { "file" }
    }
}
