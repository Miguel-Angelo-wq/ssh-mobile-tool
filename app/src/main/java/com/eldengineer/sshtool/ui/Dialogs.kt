package com.eldengineer.sshtool.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.eldengineer.sshtool.ssh.Prompt
import com.eldengineer.sshtool.ssh.Prompts
import com.eldengineer.sshtool.ssh.SecretAnswer

/** Shows whatever the SSH threads are waiting on (host key, password, OTP). Put it on every screen. */
@Composable
fun PromptHost(prompts: Prompts) {
    val p by prompts.current.collectAsState()
    when (val prompt = p) {
        is Prompt.HostKey -> HostKeyDialog(prompt)
        is Prompt.Secret -> SecretDialog(prompt)
        null -> {}
    }
}

@Composable
private fun HostKeyDialog(p: Prompt.HostKey) {
    AlertDialog(
        onDismissRequest = { p.answer.complete(false) },
        title = { Text(if (p.changed) "⚠ Host key CHANGED" else "New host") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (p.changed) {
                    Text(
                        "The key of ${p.address} is different from the one saved. This happens after a server " +
                            "reinstall, but it can also mean someone is intercepting the connection.",
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text("First connection to ${p.address}. Check that the fingerprint matches the server:")
                }
                Text(p.keyType, style = MaterialTheme.typography.labelMedium)
                Text(p.fingerprint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = { p.answer.complete(true) }) { Text(if (p.changed) "Accept new key" else "Trust") }
        },
        dismissButton = { TextButton(onClick = { p.answer.complete(false) }) { Text("Cancel") } },
    )
}

@Composable
private fun SecretDialog(p: Prompt.Secret) {
    var text by remember(p) { mutableStateOf("") }
    var save by remember(p) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = { p.answer.complete(null) },
        title = { Text(p.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(p.message)
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    visualTransformation = if (p.echo) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = if (p.echo) KeyboardType.Text else KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                if (p.offerSave) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = save, onCheckedChange = { save = it })
                        Text("Save (encrypted on this phone)")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { p.answer.complete(SecretAnswer(text, save)) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = { p.answer.complete(null) }) { Text("Cancel") } },
    )
    LaunchedEffect(p) { runCatching { focus.requestFocus() } }
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismiss: String = "Cancel",
    neutral: Pair<String, () -> Unit>? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = {
            Row {
                neutral?.let { (label, action) -> TextButton(onClick = action) { Text(label) } }
                TextButton(onClick = onDismiss) { Text(dismiss) }
            }
        },
    )
}
