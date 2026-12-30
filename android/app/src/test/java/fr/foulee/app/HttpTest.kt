package fr.foulee.app

import org.junit.Assert.*
import org.junit.Ignore
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Http.rawRequest contre un vrai serveur local : JVM pure, sans Android. */
class HttpTest {
    private var requete = ""

    private fun servir(reponse: ByteArray, appel: (Int) -> Http.Response): Http.Response = ServerSocket(0).use { s ->
        val fil = thread {
            s.accept().use { c ->
                val entree = c.getInputStream()
                val tampon = ByteArray(8192)
                val n = entree.read(tampon)
                requete = String(tampon, 0, maxOf(n, 0))
                c.getOutputStream().apply { write(reponse); flush() }
            }
        }
        try { appel(s.localPort) } finally { fil.join(5000) }
    }

    private fun appel(reponse: String, corps: String? = null, methode: String = "GET") =
        servir(reponse.toByteArray()) { port -> Http.rawRequest("127.0.0.1", port, "strava.test", methode, "/api/x?a=1", mapOf("Authorization" to "Bearer faux"), corps, 5000) }

    @Test fun `ligne de requete, hote, entetes et reponse`() {
        val r = appel("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n{\"é\":1}")
        assertEquals(200, r.code); assertEquals("{\"é\":1}", r.body)
        assertTrue(requete.startsWith("GET /api/x?a=1 HTTP/1.1\r\nHost: strava.test\r\nConnection: close\r\n"))
        assertTrue(requete.contains("Authorization: Bearer faux\r\n"))
    }

    @Test fun `corps envoye avec sa longueur en octets`() {
        appel("HTTP/1.1 201 Created\r\n\r\n", corps = "été", methode = "POST")
        assertTrue(requete.contains("Content-Length: 5\r\n"))
    }

    @Test fun `reponse en morceaux recollee, extensions comprises`() {
        val r = appel("HTTP/1.1 503 X\r\nTransfer-Encoding: chunked\r\n\r\n4\r\nWiki\r\n5;ext=1\r\npedia\r\n0\r\n\r\n")
        assertEquals(503, r.code); assertEquals("Wikipedia", r.body)
    }

    @Test(expected = IOException::class) fun `reponse sans entete terminee refusee`() { appel("n'importe quoi") }
    @Test(expected = IOException::class) fun `ligne d'etat illisible refusee`() { appel("HTTP\r\n\r\n") }

    @Ignore("Bug connu (audit, Http.kt chunked) : un morceau tronqué lève IndexOutOfBoundsException au lieu d'IOException")
    @Test(expected = IOException::class) fun `morceau tronque refuse proprement`() { appel("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nff\r\ncourt") }

    @Ignore("Bug connu (audit, Http.kt chunked) : une taille illisible lève NumberFormatException au lieu d'IOException")
    @Test(expected = IOException::class) fun `taille de morceau illisible`() { appel("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\ncourt") }

    @Test fun `encodage OAuth et chaine de requete`() {
        assertEquals("a%20b%2A~%2F", Http.encode("a b*~/"))
        assertEquals("k=v%20w&z=%3D", Http.query(linkedMapOf("k" to "v w", "z" to "=")))
        assertEquals(mapOf("a" to "1 2", "b" to "x=y"), Http.parseQuery("a=1%202&b=x=y&vide"))
    }

    @Ignore("Fonction absente : rawRequest lit la réponse sans aucune limite de taille (audit V2)")
    @Test(expected = IOException::class) fun `reponse trop grosse refusee`() { appel("HTTP/1.1 200 OK\r\n\r\n" + "x".repeat(20_000_000)) }

    @Ignore("Fonction absente : rawRequest ne vérifie pas Content-Length, une réponse tronquée passe pour complète")
    @Test(expected = IOException::class) fun `Content-Length incoherent refuse`() { appel("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\ncourt") }

    @Test(expected = java.net.SocketTimeoutException::class) fun `un serveur muet ne bloque pas au-dela du delai`() {
        ServerSocket(0).use { s -> Http.rawRequest("127.0.0.1", s.localPort, "strava.test", "GET", "/", emptyMap(), null, 300) }
    }
}
