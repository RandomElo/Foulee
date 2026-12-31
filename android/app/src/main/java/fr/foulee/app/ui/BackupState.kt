package fr.foulee.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.foulee.app.data.Backup
import fr.foulee.app.data.BackupError
import fr.foulee.app.data.Db

/** Saving and restoring the settings file. [restored] applies what a restore wrote; [io] runs a block off the main thread. */
class BackupState(private val context: Context, private val db: Db, private val io: (() -> Unit) -> Unit, private val restored: () -> Unit) {
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set

    /** Raised by each restore: the settings fields on screen are rebuilt from it. */
    var version by mutableStateOf(0)
        private set

    /** Typed before the file picker opens, used when it answers. In memory only. */
    var passphrase: CharArray? = null

    fun save(uri: Uri?) = withPassphrase(uri) { target, pass ->
        val bytes = Backup.export(context, pass)
        checkNotNull(context.contentResolver.openOutputStream(target, "wt")).use { it.write(bytes) }
        db.addLog("I", "reglage", "réglages sauvegardés")
        "Sauvegardé."
    }

    fun restore(uri: Uri, pass: CharArray) {
        passphrase = pass
        withPassphrase(uri) { source, secret ->
            val bytes = checkNotNull(context.contentResolver.openInputStream(source)).use(Backup::read)
            val account = Backup.restore(context, bytes, secret)
            restored()
            version++
            db.addLog("I", "reglage", "réglages restaurés")
            if (account) "Restauré." else "Restauré. Compte Garmin actuel gardé."
        }
    }

    /** [uri] is null when the picker was closed. */
    private fun withPassphrase(uri: Uri?, block: (Uri, CharArray) -> String) {
        val pass = passphrase
        passphrase = null
        if (uri == null || busy) return
        if (pass == null) {
            message = "Recommence."
            return
        }
        busy = true
        message = ""
        io {
            message = try {
                block(uri, pass)
            } catch (e: BackupError) {
                e.message.orEmpty()
            } catch (e: Exception) {
                // The class only: a message could quote what was being read
                db.addLog("E", "reglage", "sauvegarde : ${e.javaClass.simpleName}")
                "Impossible d'accéder au fichier."
            } finally {
                pass.fill(' ')
                busy = false
            }
        }
    }
}
