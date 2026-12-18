package com.eldengineer.sshtool.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.eldengineer.sshtool.App
import com.eldengineer.sshtool.files.FileManager
import com.eldengineer.sshtool.files.OpenedFile
import com.eldengineer.sshtool.files.RemoteEntry
import com.eldengineer.sshtool.files.TransferCancelled
import com.eldengineer.sshtool.ssh.ActiveSession
import com.eldengineer.sshtool.ssh.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class OpenMode { DEFAULT, CHOOSER, EDIT, AS_TEXT }

/** The file window: lists the folder the terminal is in; tap a file to open it with a phone app. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FilePanel(app: App, session: ActiveSession, onDismiss: () -> Unit, onTypeInTerminal: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var path by remember { mutableStateOf<String?>(null) }
    var shellPath by remember { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var showHidden by remember { mutableStateOf(false) }
    val opened by session.openedFiles.collectAsState()
    val transfer by app.files.transfer.collectAsState()

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    fun load(target: String) {
        loading = true; error = null
        scope.launch {
            try {
                val (canon, list) = withContext(Dispatchers.IO) {
                    val c = session.remote.canonical(target)
                    c to session.remote.list(c)
                }
                path = canon; entries = list
                session.lastPanelPath = canon
            } catch (e: Exception) {
                error = SessionManager.describe(e)
                if (path == null) path = target
            } finally {
                loading = false
            }
        }
    }

    /** Jump to the folder the shell is in now (or home/last folder when it cannot be found). */
    fun followTerminal() {
        loading = true
        scope.launch {
            val target = withContext(Dispatchers.IO) {
                val cwd = runCatching { session.remote.shellCwd() }.getOrNull()
                shellPath = cwd
                cwd ?: session.lastPanelPath ?: runCatching { session.remote.home() }.getOrDefault("/")
            }
            load(target)
        }
    }

    LaunchedEffect(Unit) { followTerminal() }

    fun launch(f: OpenedFile, mode: OpenMode) {
        val intent = when (mode) {
            OpenMode.DEFAULT -> app.files.intent(f)
            OpenMode.EDIT -> app.files.intent(f, edit = true)
            OpenMode.AS_TEXT -> app.files.intent(f, mime = "text/plain")
            OpenMode.CHOOSER -> Intent.createChooser(app.files.intent(f), "Open ${f.name} with")
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            // nothing registered for that type: let the user pick any app
            runCatching {
                context.startActivity(Intent.createChooser(app.files.intent(f, mime = "*/*"), "Open ${f.name} with"))
            }.onFailure { toast("No app can open ${f.name}") }
        }
    }

    fun open(e: RemoteEntry, mode: OpenMode) {
        scope.launch {
            try {
                val f = app.files.fetchTemp(session, e)
                launch(f, mode)
            } catch (_: TransferCancelled) {
                toast("Cancelled")
            } catch (ex: Exception) {
                toast("Could not open: ${SessionManager.describe(ex)}")
            }
        }
    }

    fun download(e: RemoteEntry) {
        scope.launch {
            try {
                toast("Saved to ${app.files.saveToDownloads(session, e)}")
            } catch (_: TransferCancelled) {
                toast("Cancelled")
            } catch (ex: Exception) {
                toast("Download failed: ${SessionManager.describe(ex)}")
            }
        }
    }

    fun upload(f: OpenedFile, force: Boolean = false) {
        scope.launch {
            try {
                when (app.files.upload(session, f, force)) {
                    com.eldengineer.sshtool.files.UploadResult.Ok -> toast("Uploaded ${f.name}")
                    com.eldengineer.sshtool.files.UploadResult.RemoteChanged ->
                        toast("${f.name} changed on the server since you opened it. Long-press Upload to overwrite.")
                }
            } catch (ex: Exception) {
                toast("Upload failed: ${SessionManager.describe(ex)}")
            }
        }
    }

    val focus = remember { FocusRequester() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.92f)
                .focusRequester(focus)
                .onPreviewKeyEvent { ev ->
                    // the same shortcut closes the window (the sheet is its own window, so the activity won't see it)
                    if (ev.key == Key.F && ev.isCtrlPressed && ev.isShiftPressed) {
                        if (ev.type == KeyEventType.KeyDown) onDismiss()
                        true
                    } else false
                }
                .focusable()
        ) {
            // header -----------------------------------------------------------------------------
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { path?.let { p -> load(parentOf(p)) } }, enabled = path != null && path != "/") {
                    Icon(Icons.Default.ArrowUpward, "Up")
                }
                Text(
                    path ?: "…",
                    Modifier.weight(1f).horizontalScroll(rememberScrollState(Int.MAX_VALUE)),
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                )
                IconButton(onClick = ::followTerminal) { Icon(Icons.Default.MyLocation, "Go to terminal folder") }
                IconButton(onClick = { path?.let(::load) }) { Icon(Icons.Default.Refresh, "Refresh") }
                IconButton(onClick = { showHidden = !showHidden }) {
                    Icon(if (showHidden) Icons.Default.Visibility else Icons.Default.VisibilityOff, "Hidden files")
                }
            }
            val p = path
            if (p != null && shellPath != null && p != shellPath) {
                TextButton(
                    onClick = { onTypeInTerminal("cd -- '${p.replace("'", "'\\''")}'\r"); shellPath = p; onDismiss() },
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Icon(Icons.Default.Terminal, null, Modifier.size(18.dp))
                    Text("  cd here in the terminal")
                }
            }
            if (session.shellPid == null && session.host.trackFolder) {
                Text(
                    "Terminal folder unknown (server didn't report the shell), showing ${if (session.lastPanelPath != null) "the last folder" else "home"}.",
                    Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
            HorizontalDivider()

            LazyColumn(Modifier.weight(1f)) {
                // phone copies --------------------------------------------------------------------
                if (opened.isNotEmpty()) {
                    item {
                        Text(
                            "Opened on the phone", Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    items(opened, key = { "o" + it.id }) { f ->
                        OpenedRow(
                            f,
                            onOpen = { launch(f, OpenMode.DEFAULT) },
                            onUpload = { upload(f) },
                            onForceUpload = { upload(f, force = true) },
                            onRemove = { app.files.discard(session, f) },
                        )
                    }
                    item { HorizontalDivider(Modifier.padding(top = 6.dp)) }
                }
                error?.let { msg ->
                    item { Text(msg, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
                }
                val visible = if (showHidden) entries else entries.filterNot { it.name.startsWith(".") }
                if (!loading && error == null && visible.isEmpty()) {
                    item {
                        Text(
                            "Empty folder", Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(visible, key = { it.path }) { e ->
                    EntryRow(
                        e,
                        onClick = { if (e.isDir) load(e.path) else open(e, OpenMode.DEFAULT) },
                        onOpen = { open(e, it) },
                        onDownload = { download(e) },
                        onCopyPath = {
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("path", e.path))
                            toast("Path copied")
                        },
                        onCd = { onTypeInTerminal("cd -- '${e.path.replace("'", "'\\''")}'\r"); onDismiss() },
                    )
                }
            }

            // transfer progress --------------------------------------------------------------------
            transfer?.let { t ->
                val done by t.done.collectAsState()
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                (if (t.upload) "Uploading " else "Downloading ") + t.name,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            if (t.total > 0) {
                                LinearProgressIndicator(
                                    progress = { (done.toFloat() / t.total).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                )
                            } else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                            Text(
                                Formatter.formatShortFileSize(context, done) +
                                    if (t.total > 0) " / " + Formatter.formatShortFileSize(context, t.total) else "",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(onClick = { app.files.cancelTransfer() }) { Text("Cancel") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    e: RemoteEntry,
    onClick: () -> Unit,
    onOpen: (OpenMode) -> Unit,
    onDownload: () -> Unit,
    onCopyPath: () -> Unit,
    onCd: () -> Unit,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = { menu = true })
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                iconFor(e), null,
                tint = if (e.isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(e.name + if (e.isLink) " ↗" else "", maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        if (!e.isDir) append(Formatter.formatShortFileSize(context, e.size)).append(" · ")
                        if (e.mtime > 0) append(
                            DateUtils.getRelativeTimeSpanString(e.mtime * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                        )
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (e.isDir) {
                DropdownMenuItem(text = { Text("Open folder") }, onClick = { menu = false; onClick() })
                DropdownMenuItem(text = { Text("cd here in the terminal") }, onClick = { menu = false; onCd() })
            } else {
                DropdownMenuItem(text = { Text("Open") }, onClick = { menu = false; onOpen(OpenMode.DEFAULT) })
                DropdownMenuItem(text = { Text("Open with…") }, onClick = { menu = false; onOpen(OpenMode.CHOOSER) })
                DropdownMenuItem(text = { Text("Edit with…") }, onClick = { menu = false; onOpen(OpenMode.EDIT) })
                DropdownMenuItem(text = { Text("Open as text") }, onClick = { menu = false; onOpen(OpenMode.AS_TEXT) })
                DropdownMenuItem(text = { Text("Download to phone") }, onClick = { menu = false; onDownload() })
            }
            DropdownMenuItem(text = { Text("Copy path") }, onClick = { menu = false; onCopyPath() })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OpenedRow(f: OpenedFile, onOpen: () -> Unit, onUpload: () -> Unit, onForceUpload: () -> Unit, onRemove: () -> Unit) {
    val edited = f.modified || f.changedOnDisk()
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onOpen).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    edited -> "Edited on the phone, not uploaded"
                    f.uploadedOnce -> "Uploaded"
                    else -> "Not modified"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (edited) Accent else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (edited) {
            Box(Modifier.combinedClickable(onClick = onUpload, onLongClick = onForceUpload).padding(12.dp)) {
                Icon(Icons.Default.CloudUpload, "Upload (long-press: overwrite)", tint = Accent)
            }
        }
        IconButton(onClick = onRemove) { Icon(Icons.Default.Close, "Remove phone copy") }
        Spacer(Modifier.width(4.dp))
    }
}

private fun parentOf(p: String): String {
    val trimmed = p.trimEnd('/')
    val i = trimmed.lastIndexOf('/')
    return if (i <= 0) "/" else trimmed.substring(0, i)
}

private fun iconFor(e: RemoteEntry): ImageVector {
    if (e.isDir) return Icons.Default.Folder
    val mime = FileManager.mimeFor(e.name)
    return when {
        mime.startsWith("image/") -> Icons.Default.Image
        mime.startsWith("video/") -> Icons.Default.VideoFile
        mime.startsWith("audio/") -> Icons.Default.AudioFile
        mime == "application/pdf" -> Icons.Default.PictureAsPdf
        FileManager.extension(e.name) in setOf("py", "sh", "js", "ts", "kt", "c", "cpp", "h", "rs", "go", "java", "json", "yml", "yaml", "toml", "xml") -> Icons.Default.Code
        mime.startsWith("text/") -> Icons.Default.Description
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }
}
