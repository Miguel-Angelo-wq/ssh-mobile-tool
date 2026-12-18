package com.eldengineer.sshtool.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.eldengineer.sshtool.App
import com.eldengineer.sshtool.data.Host
import com.eldengineer.sshtool.ssh.ActiveSession
import com.eldengineer.sshtool.ssh.SessionState

class MainActivity : ComponentActivity() {

    private val app get() = application as App
    private var batteryOk by mutableStateOf(true)

    override fun onResume() {
        super.onResume()
        batteryOk = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            SshToolTheme {
                var editing by remember { mutableStateOf<Host?>(null) }
                val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
                val e = editing
                if (e != null) {
                    BackHandler { editing = null }
                    HostEditScreen(
                        initial = e,
                        onSave = { app.store.save(it); editing = null },
                        onCancel = { editing = null },
                    )
                } else {
                    HostListScreen(
                        app = app,
                        onAdd = { editing = Host() },
                        onEdit = { editing = it },
                        onConnect = { host ->
                            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                                != PackageManager.PERMISSION_GRANTED
                            ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            app.sessions.connect(host)
                            openTerminal()
                        },
                        onOpenSession = { s ->
                            app.sessions.currentId.value = s.id
                            openTerminal()
                        },
                        batteryUnrestricted = batteryOk,
                        onBattery = ::requestBatteryExemption,
                    )
                }
                PromptHost(app.prompts)
            }
        }
    }

    private fun openTerminal() = startActivity(Intent(this, TerminalActivity::class.java))

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        }.onFailure { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun HostListScreen(
    app: App,
    onAdd: () -> Unit,
    onEdit: (Host) -> Unit,
    onConnect: (Host) -> Unit,
    onOpenSession: (ActiveSession) -> Unit,
    batteryUnrestricted: Boolean,
    onBattery: () -> Unit,
) {
    val hosts by app.store.hosts.collectAsState()
    val sessions by app.sessions.sessions.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Host?>(null) }
    var forgetting by remember { mutableStateOf<Host?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("sshtool") },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(if (batteryUnrestricted) "Background: unrestricted ✓" else "Allow running in background…") },
                            onClick = { menu = false; if (!batteryUnrestricted) onBattery() },
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAdd) { Icon(Icons.Default.Add, "Add host") }
        },
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp,
                bottom = pad.calculateBottomPadding() + 88.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!batteryUnrestricted) {
                item {
                    Card(
                        onClick = onBattery,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Text(
                            "Tap to let sshtool run unrestricted in the background, so One UI does not cut " +
                                "your sessions when you switch apps.",
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            if (sessions.isNotEmpty()) {
                item { SectionTitle("Open sessions") }
                items(sessions, key = { it.id }) { s -> SessionRow(s) { onOpenSession(s) } }
                item { Spacer(Modifier.height(8.dp)) }
            }
            item { SectionTitle("Hosts") }
            if (hosts.isEmpty()) {
                item {
                    Text(
                        "No hosts yet. Tap + to add a server.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            items(hosts, key = { it.id }) { h ->
                var rowMenu by remember { mutableStateOf(false) }
                Card(
                    modifier = Modifier.fillMaxWidth().clip(CardDefaults.shape)
                        .combinedClickable(onClick = { onConnect(h) }, onLongClick = { rowMenu = true }),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Dns, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(h.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                h.address, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box {
                            IconButton(onClick = { rowMenu = true }) { Icon(Icons.Default.MoreVert, "Host menu") }
                            DropdownMenu(expanded = rowMenu, onDismissRequest = { rowMenu = false }) {
                                DropdownMenuItem(text = { Text("Connect") }, onClick = { rowMenu = false; onConnect(h) })
                                DropdownMenuItem(text = { Text("Edit") }, onClick = { rowMenu = false; onEdit(h) })
                                DropdownMenuItem(text = { Text("Duplicate") }, onClick = {
                                    rowMenu = false
                                    onEdit(h.copy(id = java.util.UUID.randomUUID().toString(), name = h.name.ifBlank { h.label } + " (copy)"))
                                })
                                DropdownMenuItem(text = { Text("Forget host key") }, onClick = { rowMenu = false; forgetting = h })
                                DropdownMenuItem(text = { Text("Delete") }, onClick = { rowMenu = false; deleting = h })
                            }
                        }
                    }
                }
            }
        }
    }

    deleting?.let { h ->
        ConfirmDialog(
            title = "Delete host?", message = "${h.label} and its saved credentials will be removed.",
            confirm = "Delete", onConfirm = { app.store.delete(h.id); deleting = null }, onDismiss = { deleting = null },
        )
    }
    forgetting?.let { h ->
        ConfirmDialog(
            title = "Forget host key?",
            message = "The next connection to ${h.hostname}:${h.port} will ask you to trust its key again.",
            confirm = "Forget", onConfirm = { app.store.forgetHostKey(h.hostname, h.port); forgetting = null },
            onDismiss = { forgetting = null },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
}

@Composable
private fun SessionRow(s: ActiveSession, onClick: () -> Unit) {
    val state by s.state.collectAsState()
    val title by s.title.collectAsState()
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Terminal, null)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(s.host.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StateDot(state)
        }
    }
}

@Composable
fun StateDot(state: SessionState) {
    val color = when (state) {
        SessionState.Connected -> Accent
        SessionState.Connecting -> Color(0xFFFFD166)
        is SessionState.Closed -> Color(0xFFFF8A80)
    }
    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
}
