package fr.foulee.app

import fr.foulee.app.data.Http
import java.io.IOException
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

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
                c.getOutputStream().apply {
                    write(reponse)
                    flush()
                }
            }
        }
        try {
            appel(s.localPort)
        } finally {
            fil.join(5000)
        }
    }

    private fun appel(reponse: String, corps: String? = null, methode: String = "GET") =
        servir(reponse.toByteArray()) { port -> Http.rawRequest("127.0.0.1", port, "strava.test", methode, "/api/x?a=1", mapOf("Authorization" to "Bearer faux"), corps, 5000) }

    @Test fun `ligne de requete, hote, entetes et reponse`() {
        val r = appel("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n{\"é\":1}")
        assertEquals(200, r.code)
        assertEquals("{\"é\":1}", r.body)
        assertTrue(requete.startsWith("GET /api/x?a=1 HTTP/1.1\r\nHost: strava.test\r\nConnection: close\r\n"))
        assertTrue(requete.contains("Authorization: Bearer faux\r\n"))
    }

    @Test fun `corps envoye avec sa longueur en octets`() {
        appel("HTTP/1.1 201 Created\r\n\r\n", corps = "été", methode = "POST")
        assertTrue(requete.contains("Content-Length: 5\r\n"))
    }

    @Test fun `reponse en morceaux recollee, extensions comprises`() {
        val r = appel("HTTP/1.1 503 X\r\nTransfer-Encoding: chunked\r\n\r\n4\r\nWiki\r\n5;ext=1\r\npedia\r\n0\r\n\r\n")
        assertEquals(503, r.code)
        assertEquals("Wikipedia", r.body)
    }

    @Test(expected = IOException::class)
    fun `reponse sans entete terminee refusee`() {
        appel("n'importe quoi")
    }

    @Test(expected = IOException::class)
    fun `ligne d'etat illisible refusee`() {
        appel("HTTP\r\n\r\n")
    }

    @Test(expected = IOException::class)
    fun `morceau tronque refuse proprement`() {
        appel("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nff\r\ncourt")
    }

    @Test(expected = IOException::class)
    fun `taille de morceau illisible`() {
        appel("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\ncourt")
    }

    @Test fun `encodage OAuth et chaine de requete`() {
        assertEquals("a%20b%2A~%2F", Http.encode("a b*~/"))
        assertEquals("k=v%20w&z=%3D", Http.query(linkedMapOf("k" to "v w", "z" to "=")))
        assertEquals(mapOf("a" to "1 2", "b" to "x=y"), Http.parseQuery("a=1%202&b=x=y&vide"))
    }

    @Test(expected = IOException::class)
    fun `reponse trop grosse refusee`() {
        appel("HTTP/1.1 200 OK\r\n\r\n" + "x".repeat(20_000_000))
    }

    @Test(expected = IOException::class)
    fun `Content-Length incoherent refuse`() {
        appel("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\ncourt")
    }

    @Test(expected = java.net.SocketTimeoutException::class)
    fun `un serveur muet ne bloque pas au-dela du delai`() {
        ServerSocket(0).use { s -> Http.rawRequest("127.0.0.1", s.localPort, "strava.test", "GET", "/", emptyMap(), null, 300) }
    }

    /** Un serveur TLS local avec un certificat auto-signé au nom de strava.home, fabriqué pour le test. */
    private fun certificat(): java.security.KeyStore {
        val dossier = java.nio.file.Files.createTempDirectory("tls").toFile()
        val fichier = java.io.File(dossier, "k.p12")
        val mdp = "x".repeat(8)
        val keytool = java.io.File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(
            keytool, "-genkeypair", "-alias", "k", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=strava.home", "-ext", "SAN=dns:strava.home",
            "-validity", "2", "-storetype", "PKCS12", "-keystore", fichier.path, "-storepass", mdp, "-keypass", mdp
        ).redirectErrorStream(true).start()
        p.inputStream.readBytes()
        assertEquals(0, p.waitFor())
        return java.security.KeyStore.getInstance("PKCS12").apply { fichier.inputStream().use { load(it, mdp.toCharArray()) } }.also { dossier.deleteRecursively() }
    }

    /** Le TLS de la JVM, pas celui que Robolectric installe pour les tests voisins. */
    private fun contexteTls() = javax.net.ssl.SSLContext.getInstance("TLS", "SunJSSE")

    private fun appelTls(hote: String, confiance: Boolean): Pair<Result<Http.Response>, String> {
        val magasin = certificat()
        val cles = javax.net.ssl.KeyManagerFactory.getInstance("SunX509", "SunJSSE").apply { init(magasin, "x".repeat(8).toCharArray()) }
        val serveur = contexteTls().apply { init(cles.keyManagers, null, null) }
        val client = if (!confiance) {
            contexteTls().apply { init(null, null, null) }.socketFactory
        } else {
            val ancres = java.security.KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setCertificateEntry("k", magasin.getCertificate("k"))
            }
            val tm = javax.net.ssl.TrustManagerFactory.getInstance("PKIX", "SunJSSE").apply { init(ancres) }
            contexteTls().apply { init(null, tm.trustManagers, null) }.socketFactory
        }
        var recu = ""
        return serveur.serverSocketFactory.createServerSocket(0).use { s ->
            val fil = thread {
                runCatching {
                    s.accept().use { c ->
                        val entree = c.getInputStream()
                        val tampon = ByteArray(8192)
                        var n = 0
                        while (!String(tampon, 0, n).contains("\r\n\r\n")) {
                            val lus = entree.read(tampon, n, tampon.size - n)
                            if (lus < 0) break
                            n += lus
                        }
                        recu = String(tampon, 0, n)
                        c.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray())
                            flush()
                        }
                        // Fermeture propre : attendre celle du client, sinon une coupure brutale peut lui faire perdre la réponse
                        c.shutdownOutput()
                        entree.read()
                    }
                }
            }
            val r = runCatching { Http.rawRequest("127.0.0.1", s.localPort, hote, "GET", "/", mapOf("Authorization" to "Bearer faux"), null, 5000, client) }
            fil.join(5000)
            r to recu
        }
    }

    @Test fun `en TLS, certificat du nom reconnu`() {
        val (r, recu) = appelTls("strava.home", confiance = true)
        assertEquals("ok", r.getOrThrow().body)
        assertTrue(recu.contains("Bearer faux"))
    }

    @Test fun `en TLS, un certificat inconnu ne recoit jamais la cle`() {
        val (r, recu) = appelTls("strava.home", confiance = false)
        assertTrue(r.exceptionOrNull() is IOException)
        assertEquals("", recu)
    }

    @Test fun `en TLS, un certificat d'un autre nom ne recoit jamais la cle`() {
        val (r, recu) = appelTls("autre.home", confiance = true)
        assertTrue(r.exceptionOrNull() is IOException)
        assertEquals("", recu)
    }
}
