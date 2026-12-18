package com.eldengineer.sshtool.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.eldengineer.sshtool.App
import com.eldengineer.sshtool.files.OpenedFile
import com.eldengineer.sshtool.files.UploadResult
import com.eldengineer.sshtool.ssh.ActiveSession
import com.eldengineer.sshtool.ssh.SessionManager
import com.eldengineer.sshtool.ssh.SessionState
import com.eldengineer.sshtool.ssh.TerminalScreen
import com.termux.terminal.KeyHandler
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import kotlinx.coroutines.launch

/**
 * The terminal. Keyboard policy: every key goes to the server, untouched. The only key the app keeps for
 * itself is Ctrl+Shift+F (file window), which terminals cannot tell apart from Ctrl+F anyway, so plain
 * Ctrl+F still reaches the shell. Nothing else (Ctrl+W, Ctrl+T, Ctrl+Tab...) is intercepted.
 */
class TerminalActivity : ComponentActivity(), TerminalScreen {

    private val app get() = application as App
    private var terminalView: TerminalView? = null

    // UI state shared between Compose and the View callbacks
    private var filesOpen by mutableStateOf(false)
    private var ctrlSticky by mutableStateOf(false)
    private var altSticky by mutableStateOf(false)
    private val pendingUploads = mutableStateListOf<Pair<ActiveSession, OpenedFile>>()

    private val prefs by lazy { getSharedPreferences("terminal", Context.MODE_PRIVATE) }
    private var fontSizePx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        fontSizePx = prefs.getInt("fontPx", (13 * resources.displayMetrics.scaledDensity).toInt())

        setContent {
            SshToolTheme {
                val sessions by app.sessions.sessions.collectAsState()
                val currentId by app.sessions.currentId.collectAsState()
                val current = sessions.firstOrNull { it.id == currentId } ?: sessions.lastOrNull()

                LaunchedEffect(sessions.isEmpty()) { if (sessions.isEmpty()) finish() }
                if (current == null) return@SshToolTheme

                TerminalScreenContent(current, sessions)
                if (filesOpen) {
                    FilePanel(
                        app = app, session = current,
                        onDismiss = { filesOpen = false; focusTerminal() },
                        onTypeInTerminal = { text -> current.terminal?.write(text) },
                    )
                }
                pendingUploads.firstOrNull()?.let { (s, f) -> UploadQuestion(s, f) }
                PromptHost(app.prompts)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        app.sessions.screen = this
        terminalView?.onScreenUpdated()
        // Came back from another app: did it edit one of the files we handed over?
        for (s in app.sessions.sessions.value) {
            for (f in app.files.checkModified(s)) {
                if (pendingUploads.none { it.second.id == f.id }) pendingUploads += s to f
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (app.sessions.screen === this) app.sessions.screen = null
    }

    // --- keyboard --------------------------------------------------------------------------------

    private fun isFilesShortcut(e: KeyEvent) =
        e.keyCode == KeyEvent.KEYCODE_F && e.isCtrlPressed && e.isShiftPressed && !e.isAltPressed && !e.isMetaPressed

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isFilesShortcut(event)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) filesOpen = !filesOpen
            return true
        }
        // Route hardware keys straight to the terminal, so Compose never uses Tab/arrows for focus moves.
        val tv = terminalView
        if (tv != null && tv.mEmulator != null && !filesOpen && tv.dispatchKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun focusTerminal() {
        terminalView?.requestFocus()
    }

    private fun showKeyboard() {
        val tv = terminalView ?: return
        tv.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(tv, 0)
    }

    private fun toggleKeyboard() {
        val tv = terminalView ?: return
        val imm = getSystemService(InputMethodManager::class.java)
        val insets = androidx.core.view.ViewCompat.getRootWindowInsets(tv)
        val visible = insets?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
        if (visible) imm.hideSoftInputFromWindow(tv.windowToken, 0) else showKeyboard()
    }

    /** Sends a special key from the extra-keys row, applying the sticky Ctrl/Alt. */
    private fun sendKey(keyCode: Int) {
        val tv = terminalView ?: return
        var mod = 0
        if (ctrlSticky) mod = mod or KeyHandler.KEYMOD_CTRL
        if (altSticky) mod = mod or KeyHandler.KEYMOD_ALT
        ctrlSticky = false; altSticky = false
        tv.handleKeyCode(keyCode, mod)
    }

    private fun sendChar(c: Char) {
        val tv = terminalView ?: return
        // inputCodePoint reads (and clears) the sticky modifiers through readControlKey/readAltKey
        tv.inputCodePoint(c.code, false, false)
    }

    private fun setFontSize(px: Int) {
        fontSizePx = px.coerceIn((7 * resources.displayMetrics.scaledDensity).toInt(), (32 * resources.displayMetrics.scaledDensity).toInt())
        prefs.edit().putInt("fontPx", fontSizePx).apply()
        terminalView?.setTextSize(fontSizePx)
    }

    // --- TerminalScreen (called by sessions) -----------------------------------------------------

    override fun onScreenUpdated(session: TerminalSession) {
        val tv = terminalView ?: return
        if (tv.mTermSession === session) tv.onScreenUpdated()
    }

    override fun onColorsChanged(session: TerminalSession) {
        val tv = terminalView ?: return
        if (tv.mTermSession === session) tv.invalidate()
    }

    private val viewClient = object : TerminalViewClient {
        private var scaleAcc = 1f
        override fun onScale(scale: Float): Float {
            if (scale < 0.9f || scale > 1.1f) {
                setFontSize((fontSizePx * if (scale > 1f) 1.1f else 0.9f).toInt())
                return 1f
            }
            return scale
        }

        override fun onSingleTapUp(e: MotionEvent?) = showKeyboard()
        override fun shouldBackButtonBeMappedToEscape() = false
        override fun shouldEnforceCharBasedInput() = false
        override fun shouldUseCtrlSpaceWorkaround() = false
        override fun isTerminalViewSelected() = true
        override fun copyModeChanged(copyMode: Boolean) {}
        override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?) = false
        override fun onKeyUp(keyCode: Int, e: KeyEvent?) = false
        override fun onLongPress(event: MotionEvent?) = false
        override fun readControlKey(): Boolean = ctrlSticky.also { if (it) ctrlSticky = false }
        override fun readAltKey(): Boolean = altSticky.also { if (it) altSticky = false }
        override fun readShiftKey() = false
        override fun readFnKey() = false
        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?) = false
        override fun onEmulatorSet() {}
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    // --- Compose ---------------------------------------------------------------------------------

    @Composable
    private fun TerminalScreenContent(current: ActiveSession, sessions: List<ActiveSession>) {
        val state by current.state.collectAsState()
        val term by current.terminalFlow.collectAsState()
        var showKeys by remember { mutableStateOf(prefs.getBoolean("extraKeys", true)) }

        Column(
            Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            TopBar(current, sessions, showKeys) { showKeys = it; prefs.edit().putBoolean("extraKeys", it).apply() }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = { ctx ->
                        TerminalView(ctx, null).apply {
                            setTerminalViewClient(viewClient)
                            setTextSize(fontSizePx)
                            setTypeface(Typeface.MONOSPACE)
                            isFocusable = true
                            isFocusableInTouchMode = true
                            keepScreenOn = false
                            terminalView = this
                        }
                    },
                    update = { tv ->
                        val t = term
                        if (t != null && tv.mTermSession !== t) {
                            tv.attachSession(t)
                            tv.requestFocus()
                        }
                    },
                    modifier = Modifier.fillMaxSize().padding(horizontal = 2.dp),
                )
                when (val st = state) {
                    SessionState.Connecting -> Box(Modifier.align(Alignment.Center)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Text("Connecting to ${current.host.address}…", Modifier.padding(top = 12.dp))
                        }
                    }
                    is SessionState.Closed -> Surface(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(st.message ?: "Disconnected", Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { app.sessions.close(current) }) { Text("Close") }
                            Button(onClick = { app.sessions.reconnect(current) }) { Text("Reconnect") }
                        }
                    }
                    SessionState.Connected -> {}
                }
            }
            if (showKeys) {
                ExtraKeysRow(
                    ctrl = ctrlSticky, alt = altSticky,
                    onCtrl = { ctrlSticky = !ctrlSticky }, onAlt = { altSticky = !altSticky },
                    onKey = ::sendKey, onChar = ::sendChar,
                )
            }
        }
    }

    @Composable
    private fun TopBar(current: ActiveSession, sessions: List<ActiveSession>, showKeys: Boolean, setShowKeys: (Boolean) -> Unit) {
        val title by current.title.collectAsState()
        val state by current.state.collectAsState()
        val forwards by current.forwards.collectAsState()
        var switcher by remember { mutableStateOf(false) }
        var more by remember { mutableStateOf(false) }
        Row(
            Modifier.fillMaxWidth().height(44.dp).background(MaterialTheme.colorScheme.surfaceContainer),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                TextButton(onClick = { switcher = true }) {
                    StateDot(state)
                    Text(
                        title, Modifier.padding(start = 8.dp).weight(1f, fill = false),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (sessions.size > 1) Text("  ${sessions.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.Default.ArrowDropDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = switcher, onDismissRequest = { switcher = false }) {
                    sessions.forEach { s ->
                        val sTitle by s.title.collectAsState()
                        val sState by s.state.collectAsState()
                        DropdownMenuItem(
                            leadingIcon = { StateDot(sState) },
                            text = { Text(sTitle + if (s.id == current.id) "  •" else "") },
                            onClick = { switcher = false; app.sessions.currentId.value = s.id },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("New session…") }, onClick = {
                        switcher = false
                        startActivity(Intent(this@TerminalActivity, MainActivity::class.java))
                    })
                }
            }
            IconButton(onClick = { filesOpen = true }, enabled = state == SessionState.Connected) {
                Icon(Icons.Default.Folder, "Files (Ctrl+Shift+F)")
            }
            IconButton(onClick = ::toggleKeyboard) { Icon(Icons.Default.Keyboard, "Keyboard") }
            Box {
                IconButton(onClick = { more = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(text = { Text("Duplicate session") }, onClick = {
                        more = false; app.sessions.connect(current.host)
                    })
                    forwards.forEach { fs ->
                        DropdownMenuItem(
                            enabled = fs.ok,
                            text = {
                                Text(
                                    if (fs.ok) "Open localhost:${fs.forward.localPort}  → ${fs.forward.remoteHost}:${fs.forward.remotePort}"
                                    else "${fs.forward.spec}: ${fs.error}"
                                )
                            },
                            onClick = { more = false; openForward(fs.forward.url) },
                        )
                    }
                    if (forwards.isNotEmpty()) HorizontalDivider()
                    if (state is SessionState.Closed) {
                        DropdownMenuItem(text = { Text("Reconnect") }, onClick = { more = false; app.sessions.reconnect(current) })
                    }
                    DropdownMenuItem(text = { Text("Paste") }, onClick = {
                        more = false
                        current.terminal?.let(::pasteInto)
                    })
                    DropdownMenuItem(text = { Text("Bigger text") }, onClick = { setFontSize((fontSizePx * 1.15f).toInt() + 1) })
                    DropdownMenuItem(text = { Text("Smaller text") }, onClick = { setFontSize((fontSizePx / 1.15f).toInt()) })
                    DropdownMenuItem(
                        text = { Text(if (showKeys) "Hide extra keys" else "Show extra keys") },
                        onClick = { more = false; setShowKeys(!showKeys) },
                    )
                    DropdownMenuItem(text = { Text("Keyboard shortcuts") }, onClick = {
                        more = false
                        Toast.makeText(
                            this@TerminalActivity,
                            "Ctrl+Shift+F opens/closes the file window.\nEvery other key goes to the server unchanged.",
                            Toast.LENGTH_LONG,
                        ).show()
                    })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Disconnect & close") }, onClick = {
                        more = false; app.sessions.close(current)
                    })
                }
            }
        }
    }

    private fun openForward(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (e: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "No browser found for $url", Toast.LENGTH_LONG).show()
        }
    }

    private fun pasteInto(t: TerminalSession) {
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: return
        t.emulator?.paste(text)
    }

    @Composable
    private fun UploadQuestion(s: ActiveSession, f: OpenedFile) {
        val scope = rememberCoroutineScope()
        var conflict by remember(f.id) { mutableStateOf(false) }
        var busy by remember(f.id) { mutableStateOf(false) }

        fun done() {
            app.files.markAsked(s, f)
            pendingUploads.removeAll { it.second.id == f.id }
        }

        fun upload(force: Boolean) {
            busy = true
            scope.launch {
                try {
                    when (app.files.upload(s, f, force)) {
                        UploadResult.Ok -> {
                            Toast.makeText(this@TerminalActivity, "Uploaded ${f.name}", Toast.LENGTH_SHORT).show()
                            done()
                        }
                        UploadResult.RemoteChanged -> conflict = true
                    }
                } catch (e: Exception) {
                    Toast.makeText(this@TerminalActivity, "Upload failed: ${SessionManager.describe(e)}", Toast.LENGTH_LONG).show()
                    done()
                } finally {
                    busy = false
                }
            }
        }

        if (conflict) {
            ConfirmDialog(
                title = "Changed on the server",
                message = "${f.remotePath} was modified on ${s.host.label} after you opened it. Overwrite it with your version?",
                confirm = "Overwrite", onConfirm = { conflict = false; upload(true) },
                onDismiss = { conflict = false; done() }, dismiss = "Not now",
            )
        } else if (!busy) {
            ConfirmDialog(
                title = "Upload changes?",
                message = "${f.name} was edited on the phone. Upload it back to ${s.host.label}:${f.remotePath}?",
                confirm = "Upload", onConfirm = { upload(false) },
                onDismiss = { done() }, dismiss = "Not now",
                neutral = "Discard" to { app.files.discard(s, f); pendingUploads.removeAll { it.second.id == f.id } },
            )
        } else {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = {}, confirmButton = {},
                title = { Text("Uploading…") },
                text = { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp)); Text(f.name)
                } },
            )
        }
    }
}

@Composable
private fun ExtraKeysRow(
    ctrl: Boolean, alt: Boolean,
    onCtrl: () -> Unit, onAlt: () -> Unit,
    onKey: (Int) -> Unit, onChar: (Char) -> Unit,
) {
    val keys: List<Pair<String, () -> Unit>> = listOf(
        "ESC" to { onKey(KeyEvent.KEYCODE_ESCAPE) },
        "TAB" to { onKey(KeyEvent.KEYCODE_TAB) },
        (if (ctrl) "CTRL●" else "CTRL") to onCtrl,
        (if (alt) "ALT●" else "ALT") to onAlt,
        "←" to { onKey(KeyEvent.KEYCODE_DPAD_LEFT) },
        "↓" to { onKey(KeyEvent.KEYCODE_DPAD_DOWN) },
        "↑" to { onKey(KeyEvent.KEYCODE_DPAD_UP) },
        "→" to { onKey(KeyEvent.KEYCODE_DPAD_RIGHT) },
        "HOME" to { onKey(KeyEvent.KEYCODE_MOVE_HOME) },
        "END" to { onKey(KeyEvent.KEYCODE_MOVE_END) },
        "PGUP" to { onKey(KeyEvent.KEYCODE_PAGE_UP) },
        "PGDN" to { onKey(KeyEvent.KEYCODE_PAGE_DOWN) },
        "|" to { onChar('|') },
        "/" to { onChar('/') },
        "-" to { onChar('-') },
        "~" to { onChar('~') },
    )
    Row(
        Modifier.fillMaxWidth().height(42.dp).background(MaterialTheme.colorScheme.surfaceContainer)
            .horizontalScrollCompat(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        keys.forEach { (label, action) ->
            val active = label.endsWith("●")
            TextButton(
                onClick = action,
                modifier = Modifier.height(42.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
            ) {
                Text(
                    label.removeSuffix("●"),
                    color = if (active) Accent else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun Modifier.horizontalScrollCompat(): Modifier =
    this.then(Modifier.horizontalScroll(rememberScrollState()))
