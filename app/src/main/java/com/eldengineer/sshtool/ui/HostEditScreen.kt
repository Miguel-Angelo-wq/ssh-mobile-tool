package com.eldengineer.sshtool.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eldengineer.sshtool.data.AuthType
import com.eldengineer.sshtool.data.Host
import com.eldengineer.sshtool.data.PortForward

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostEditScreen(initial: Host, onSave: (Host) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(initial.name) }
    var hostname by remember { mutableStateOf(initial.hostname) }
    var port by remember { mutableStateOf(initial.port.toString()) }
    var username by remember { mutableStateOf(initial.username) }
    var auth by remember { mutableStateOf(initial.authType) }
    var password by remember { mutableStateOf(initial.password) }
    var key by remember { mutableStateOf(initial.privateKey) }
    var passphrase by remember { mutableStateOf(initial.keyPassphrase) }
    var track by remember { mutableStateOf(initial.trackFolder) }
    var forwardsText by remember { mutableStateOf(initial.forwards.joinToString("\n") { it.spec }) }
    var showPassword by remember { mutableStateOf(false) }
    var keyError by remember { mutableStateOf<String?>(null) }

    val pickKey = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        }.onSuccess { bytes ->
            val text = String(bytes, Charsets.UTF_8)
            if (bytes.size > 64 * 1024 || !text.contains("PRIVATE KEY")) {
                keyError = "That file does not look like a private key"
            } else {
                key = text; keyError = null
            }
        }.onFailure { keyError = it.message }
    }

    val portNum = port.toIntOrNull()
    val forwards = PortForward.parseAll(forwardsText)
    val valid = hostname.isNotBlank() && username.isNotBlank() && portNum != null && portNum in 1..65535 &&
        (auth == AuthType.PASSWORD || key.isNotBlank()) && forwards.isSuccess

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (initial.hostname.isEmpty()) "New host" else "Edit host") },
                navigationIcon = { IconButton(onClick = onCancel) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    TextButton(enabled = valid, onClick = {
                        onSave(
                            initial.copy(
                                name = name.trim(), hostname = hostname.trim(), port = portNum ?: 22,
                                username = username.trim(), authType = auth,
                                password = if (auth == AuthType.KEY) "" else password,
                                privateKey = if (auth == AuthType.PASSWORD) "" else key,
                                keyPassphrase = if (auth == AuthType.PASSWORD) "" else passphrase,
                                trackFolder = track,
                                forwards = forwards.getOrDefault(emptyList()),
                            )
                        )
                    }) { Text("Save") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    hostname, { hostname = it }, label = { Text("Host or IP") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("Port") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(0.4f),
                )
            }
            OutlinedTextField(
                username, { username = it }, label = { Text("Username") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii), modifier = Modifier.fillMaxWidth(),
            )

            Text("Authentication", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(auth == AuthType.PASSWORD, { auth = AuthType.PASSWORD }, label = { Text("Password") })
                FilterChip(auth == AuthType.KEY, { auth = AuthType.KEY }, label = { Text("Key") })
                FilterChip(auth == AuthType.KEY_AND_PASSWORD, { auth = AuthType.KEY_AND_PASSWORD }, label = { Text("Key + password") })
            }

            if (auth != AuthType.KEY) {
                OutlinedTextField(
                    password, { password = it }, label = { Text("Password") }, singleLine = true,
                    supportingText = { Text("Leave empty to be asked on every connection") },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility, "Show password")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (auth != AuthType.PASSWORD) {
                OutlinedTextField(
                    key, { key = it; keyError = null }, label = { Text("Private key") },
                    placeholder = { Text("-----BEGIN OPENSSH PRIVATE KEY-----\n…") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                    minLines = 3, maxLines = 6, isError = keyError != null,
                    supportingText = { Text(keyError ?: "Paste the key or import the file (OpenSSH, PEM or PuTTY)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(onClick = { pickKey.launch(arrayOf("*/*")) }) { Text("Import key file…") }
                OutlinedTextField(
                    passphrase, { passphrase = it }, label = { Text("Key passphrase (if any)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text("Port forwarding", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            OutlinedTextField(
                forwardsText, { forwardsText = it }, label = { Text("Local forwards (ssh -L)") },
                placeholder = { Text("8080:localhost:80\n3000") },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                minLines = 2, maxLines = 8, isError = forwards.isFailure,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                supportingText = {
                    Text(
                        forwards.exceptionOrNull()?.message?.let { "Error: $it" }
                            ?: ("One per line: phonePort:host:serverPort (host as seen from the server), or just " +
                                "a port to use the same one. Then open http://localhost:phonePort in the browser.")
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("File window follows the terminal folder")
                    Text(
                        "Starts your login shell through a tiny wrapper so the app knows which folder you cd'd " +
                            "into. Turn off for servers that are not Linux/macOS (routers, Windows).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(track, { track = it })
            }
            Text(
                "Credentials are stored encrypted with a key held in the phone's secure hardware.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
