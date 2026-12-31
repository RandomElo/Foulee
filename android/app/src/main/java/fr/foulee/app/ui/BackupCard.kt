package fr.foulee.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import fr.foulee.app.data.Backup

/** One encrypted file, placed and picked with Android's own file screens. */
@Composable
fun BackupCard(state: AppState) {
    val backup = state.backup
    var saving by remember { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { backup.save(it) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked = it?.toString() }
    val idle = !backup.busy && !state.syncing
    FoldCard(title = "Sauvegarde") {
        Button({ saving = true }, Modifier.fillMaxWidth(), enabled = idle) { Text("Sauvegarder mes réglages") }
        OutlinedButton({ open.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = idle) { Text("Restaurer") }
        val status = if (backup.busy) "Chiffrement…" else backup.message
        if (status.isNotEmpty()) Muted(status, Modifier.padding(top = 8.dp), size = 14)
    }
    if (saving) {
        PassphraseDialog(confirm = true, onClose = { saving = false }) {
            saving = false
            backup.passphrase = it
            create.launch("foulee-reglages.foulee")
        }
    }
    picked?.let { uri ->
        PassphraseDialog(confirm = false, onClose = { picked = null }) {
            picked = null
            backup.restore(Uri.parse(uri), it)
        }
    }
}

/** [confirm]: a new passphrase, typed twice. Never saved in the instance state. */
@Composable
private fun PassphraseDialog(confirm: Boolean, onClose: () -> Unit, onDone: (CharArray) -> Unit) {
    val pal = LocalPal.current
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val valid = if (confirm) first.length >= Backup.MIN_PASSPHRASE && first == second else first.isNotEmpty()

    @Composable
    fun field(value: String, label: String, onChange: (String) -> Unit) = OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
    )
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = pal.card,
        titleContentColor = pal.text,
        textContentColor = pal.text,
        title = { Text("Phrase de passe") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                field(first, if (confirm) "${Backup.MIN_PASSPHRASE} caractères minimum" else "Phrase") { first = it }
                if (confirm) {
                    field(second, "Encore une fois") { second = it }
                    Muted("Oubliée, la sauvegarde est perdue.", size = 13)
                } else {
                    Muted("Remplace les réglages actuels.", size = 13)
                }
            }
        },
        confirmButton = { TextButton({ onDone(first.toCharArray()) }, enabled = valid) { Text(if (confirm) "Continuer" else "Restaurer") } },
        dismissButton = { TextButton(onClose) { Text("Annuler") } }
    )
}
