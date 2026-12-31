package fr.foulee.app

import android.content.Context
import fr.foulee.app.data.Backup
import fr.foulee.app.data.BackupError
import fr.foulee.app.data.Secret
import fr.foulee.app.data.Settings
import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private val phrase = "une phrase de test".toCharArray()
    private val prefs get() = contexte.getSharedPreferences("foulee", Context.MODE_PRIVATE)
    private val map get() = contexte.getSharedPreferences("foulee-carte", Context.MODE_PRIVATE)

    @Before fun preparer() {
        prefs.edit().clear().commit()
        map.edit().clear().commit()
        connecter(contexte)
        val settings = Settings(contexte)
        settings.saveRefs(19.0, 1000.0, 2100.0, 4700.0, 190, 45)
        settings.stravaUrl = "https://strava.test"
        settings.stravaKey = "fausse-cle"
        settings.style = "neo"
        settings.autoCheck = false
        map.edit().putBoolean("routes", true).commit()
    }

    private fun vider() {
        prefs.edit().clear().commit()
        map.edit().clear().commit()
    }

    @Test fun `aller-retour, secrets rechiffres avec la cle du nouveau telephone`() {
        val fichier = Backup.export(contexte, phrase)
        vider()
        val autre = javax.crypto.spec.SecretKeySpec(ByteArray(32) { 7 }, "AES")
        Secret.keySource = { autre }
        assertTrue(Backup.restore(contexte, fichier, phrase))
        val settings = Settings(contexte)
        assertEquals("faux-jeton", settings.oauth1Token)
        assertEquals("faux-acces", settings.accessToken)
        assertEquals("fausse-cle", settings.stravaKey)
        assertEquals("https://strava.test", settings.stravaUrl)
        assertEquals("test-user", settings.displayName)
        assertEquals("neo", settings.style)
        assertFalse(settings.autoCheck)
        assertEquals(19f, prefs.getFloat("ref_vma", 0f))
        assertEquals(1000f, prefs.getFloat("ref_5k", 0f))
        assertEquals(190, prefs.getInt("ref_hrmax", 0))
        assertTrue(map.getBoolean("routes", false))
        assertTrue(Secret.isEncrypted(prefs.getString("stravaKey", "")!!))
    }

    @Test fun `rien de lisible dans le fichier, sel et IV differents a chaque fois`() {
        val a = Backup.export(contexte, phrase)
        val texte = String(a, Charsets.ISO_8859_1)
        for (mot in listOf("fausse-cle", "faux-jeton", "faux-secret", "strava.test", "test-user", "ref_vma")) assertFalse(mot, texte.contains(mot))
        assertFalse(a.contentEquals(Backup.export(contexte, phrase)))
    }

    private fun refuse(fichier: ByteArray, avec: CharArray = phrase) {
        val avant = prefs.all.toMap()
        assertThrows(BackupError::class.java) { Backup.restore(contexte, fichier, avec) }
        assertEquals(avant, prefs.all.toMap())
    }

    @Test fun `mauvaise phrase - refus sans rien ecrire`() {
        val fichier = Backup.export(contexte, phrase)
        Settings(contexte).saveRefs(12.0, 0.0, 0.0, 0.0, 0, 0)
        refuse(fichier, "une autre phrase".toCharArray())
    }

    @Test fun `fichier corrompu, tronque ou etranger - refus sans rien ecrire`() {
        val fichier = Backup.export(contexte, phrase)
        fun abime(i: Int) = fichier.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
        // magic, iterations, salt, IV, contents, tag
        for (i in listOf(0, 11, 12, 28, 45, fichier.size - 1)) refuse(abime(i))
        refuse(fichier.copyOf(fichier.size - 5))
        refuse(fichier.copyOf(20))
        refuse(ByteArray(0))
        refuse("""{"stravaUrl":"https://ailleurs.test"}""".toByteArray())
        // An absurd number of iterations is refused without being computed
        refuse(fichier.copyOf().also { it[8] = 0x7f })
    }

    @Test fun `un fichier trop gros n'est pas charge`() {
        assertThrows(BackupError::class.java) { Backup.read(ByteArrayInputStream(ByteArray(1_000_000))) }
        assertArrayEquals(byteArrayOf(1, 2), Backup.read(ByteArrayInputStream(byteArrayOf(1, 2))))
    }

    @Test fun `un autre compte Garmin connecte est garde`() {
        val fichier = Backup.export(contexte, phrase)
        prefs.edit().putString("displayName", "autre").putString("oauth1Token", Secret.encrypt("autre-jeton")).commit()
        assertFalse(Backup.restore(contexte, fichier, phrase))
        assertEquals("autre-jeton", Settings(contexte).oauth1Token)
        assertEquals("autre", Settings(contexte).displayName)
    }

    @Test fun `la cle Strava ne suit jamais une autre adresse`() {
        prefs.edit().remove("stravaUrl").remove("stravaKey").commit()
        Settings(contexte).stravaUrl = "https://autre.test"
        val fichier = Backup.export(contexte, phrase)
        Settings(contexte).stravaUrl = "https://actuelle.test"
        Settings(contexte).stravaKey = "cle-actuelle"
        Settings(contexte).stravaCursor = "hier"
        Backup.restore(contexte, fichier, phrase)
        assertNull(Settings(contexte).stravaKey)
        assertNull(Settings(contexte).stravaCursor)
        assertEquals("https://autre.test", Settings(contexte).stravaUrl)
    }

    @Test fun `adresse Strava par defaut quand rien n'est saisi`() {
        vider()
        assertEquals("https://strava.home", Settings(contexte).stravaUrl)
        Settings(contexte).stravaUrl = null
        assertEquals("https://strava.home", Settings(contexte).stravaUrl)
        assertNull(Settings(contexte).stravaKey)
    }
}
