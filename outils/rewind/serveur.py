"""Local page, bound to 127.0.0.1 only. No CORS, strict Host/Origin, custom header on every POST."""
import hashlib
import http.client
import json
import os
import pathlib
import secrets
import sys
import tempfile
import threading
import time
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

import rendu
import rewind
import source_strava

ICI = pathlib.Path(__file__).resolve().parent
MAX_ENVOI = 3 * 2**30
CSP_PAGE = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; media-src 'self'; frame-ancestors 'none'; base-uri 'none'"
# Fingerprint of the code loaded by this process: a newer launch replaces an instance whose value differs.
VERSION = hashlib.sha256(b"".join(p.read_bytes() for p in sorted(ICI.glob("*.py"))
                                  if not p.name.startswith("test_"))).hexdigest()[:12]


class Etat:
    def __init__(self, temp):
        self.temp = pathlib.Path(temp)
        self.jobs = {}
        self.verrou = threading.Lock()


def resumes():
    """Names of the recaps kept on disk, latest first."""
    dossier = rewind.dossier_sorties()
    return [p.name for p in sorted(dossier.glob("*.html"), key=lambda p: p.stat().st_mtime, reverse=True)]


def oublier_envois(etat):
    """Removes the uploaded archives, except the one being read."""
    with etat.verrou:
        for ident, job in list(etat.jobs.items()):
            if job["etat"] != "calcul":
                job["zip"].unlink(missing_ok=True)
                del etat.jobs[ident]


def generer(etat, job, annee, nom):
    def avancement(n, total):
        job.update(fait=n, total=total)
    try:
        donnees = source_strava.construire(job["zip"], annee, nom, avancement=avancement)
        sortie = rewind.libre(rewind.dossier_sorties() / rewind.nom_fichier(donnees))
        rewind.ecrire(sortie, rendu.rendre(donnees))
        job.update(etat="pret", sortie=sortie)
    except source_strava.ArchiveInvalide as e:
        job.update(etat="erreur", message=str(e))
    except Exception as e:  # never leave the page waiting
        print(repr(e), file=sys.stderr)
        job.update(etat="erreur", message="génération impossible (détail dans le terminal)")


class Page(BaseHTTPRequestHandler):
    server_version = "rewind"

    def log_message(self, *args):
        pass

    def envoyer(self, code, corps, type_="application/json; charset=utf-8", csp=None):
        if isinstance(corps, dict):
            corps = json.dumps(corps, ensure_ascii=False)
        data = corps if isinstance(corps, bytes) else corps.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", type_)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Cross-Origin-Resource-Policy", "same-origin")
        self.send_header("X-Frame-Options", "DENY")
        if csp:
            self.send_header("Content-Security-Policy", csp)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def hote_local(self):
        port = self.server.server_address[1]
        return self.headers.get("Host") in (f"127.0.0.1:{port}", f"localhost:{port}")

    def job(self, q):
        return self.server.etat.jobs.get(q.get("id", [""])[0])

    def do_GET(self):
        if not self.hote_local():
            return self.envoyer(421, {"message": "hôte refusé"})
        url = urlsplit(self.path)
        q = parse_qs(url.query)
        if url.path == "/":
            return self.envoyer(200, (ICI / "page.html").read_text(encoding="utf-8"), "text/html; charset=utf-8", CSP_PAGE)
        if url.path == "/tuto.mp4":  # kept out of the repository: it is filmed from a real account
            video = rewind.dossier_sorties() / "tuto-strava.mp4"
            if video.is_file():
                return self.envoyer(200, video.read_bytes(), "video/mp4")
        if url.path == "/version":
            return self.envoyer(200, {"version": VERSION})
        if url.path == "/resumes":
            return self.envoyer(200, {"resumes": resumes()})
        job = self.job(q)
        if job and url.path == "/etat":
            return self.envoyer(200, {k: job[k] for k in ("etat", "fait", "total", "message") if k in job})
        if job and url.path == "/resume" and job["etat"] == "pret":
            return self.envoyer(200, job["sortie"].read_text(encoding="utf-8"), "text/html; charset=utf-8")
        return self.envoyer(404, {"message": "introuvable"})

    do_HEAD = do_GET

    def do_POST(self):
        self.close_connection = True
        port = self.server.server_address[1]
        origine = self.headers.get("Origin")
        # The custom header forces a CORS preflight for any other site, which is never granted.
        if (not self.hote_local() or self.headers.get("X-Rewind") != "1"
                or origine not in (None, f"http://127.0.0.1:{port}", f"http://localhost:{port}")):
            return self.envoyer(403, {"message": "requête refusée"})
        url = urlsplit(self.path)
        q = parse_qs(url.query)
        etat = self.server.etat
        if url.path == "/importer":
            return self.importer(etat)
        if url.path == "/quitter":
            self.envoyer(200, {})
            return threading.Thread(target=self.server.shutdown, daemon=True).start()
        if url.path == "/supprimer":
            nom = q.get("fichier", [""])[0]
            if nom not in resumes():  # only a name listed by the folder itself: no path can be forged
                return self.envoyer(404, {"message": "introuvable"})
            (rewind.dossier_sorties() / nom).unlink(missing_ok=True)
            oublier_envois(etat)
            return self.envoyer(200, {})
        job = self.job(q)
        if job and url.path == "/generer":
            try:
                annee = int(q["annee"][0])
            except (KeyError, ValueError):
                return self.envoyer(400, {"message": "année invalide"})
            with etat.verrou:
                if job["etat"] == "calcul":
                    return self.envoyer(409, {"message": "déjà en cours"})
                job.update(etat="calcul", fait=0, total=0)
            threading.Thread(target=generer, args=(etat, job, annee, q.get("nom", [""])[0]), daemon=True).start()
            return self.envoyer(202, {})
        return self.envoyer(404, {"message": "introuvable"})

    def importer(self, etat):
        try:
            taille = int(self.headers.get("Content-Length", ""))
        except ValueError:
            return self.envoyer(411, {"message": "taille inconnue"})
        if not 0 < taille <= MAX_ENVOI:
            return self.envoyer(413, {"message": "archive trop grosse (3 Go au plus)"})
        with etat.verrou:  # only one archive is kept on disk
            for ancien, job in list(etat.jobs.items()):
                if job["etat"] != "calcul":
                    job["zip"].unlink(missing_ok=True)
                    if job["etat"] != "pret":
                        del etat.jobs[ancien]
        ident = secrets.token_urlsafe(16)
        chemin = etat.temp / f"{ident}.zip"
        self.connection.settimeout(60)
        try:
            reste = taille
            with open(chemin, "wb") as f:
                while reste:
                    bloc = self.rfile.read(min(reste, 2**20))
                    if not bloc:
                        break
                    f.write(bloc)
                    reste -= len(bloc)
            if reste:
                raise source_strava.ArchiveInvalide("envoi interrompu")
            apercu = source_strava.apercu(chemin)
        except source_strava.ArchiveInvalide as e:
            chemin.unlink(missing_ok=True)
            return self.envoyer(400, {"message": str(e)})
        except OSError:  # timeout, lost connection, disk full
            chemin.unlink(missing_ok=True)
            return self.envoyer(500, {"message": "envoi impossible (connexion ou disque plein)"})
        etat.jobs[ident] = {"etat": "recu", "zip": chemin}
        return self.envoyer(200, {"id": ident, **apercu})


def creer(port, temp):
    serveur = ThreadingHTTPServer(("127.0.0.1", port), Page)
    serveur.etat = Etat(temp)
    return serveur


def appeler(port, methode, chemin, **entetes):
    connexion = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
    try:
        connexion.request(methode, chemin, headers=entetes)
        reponse = connexion.getresponse()
        return reponse, reponse.read()
    finally:
        connexion.close()


def remplacer(port):
    """Asks an outdated instance of this tool to stop. Anything else on the port is left alone."""
    try:
        reponse, corps = appeler(port, "GET", "/version")
        if reponse.getheader("Server", "").split(" ")[0] != Page.server_version:
            return False
        if reponse.status == 200 and json.loads(corps).get("version") == VERSION:
            return False
        return appeler(port, "POST", "/quitter", **{"X-Rewind": "1"})[0].status == 200
    except (OSError, ValueError, http.client.HTTPException):
        return False


def demarrer(port, temp):
    """The server on this port, taking over from an outdated instance. None if the port stays busy."""
    try:
        return creer(port, temp)
    except OSError:
        if not remplacer(port):
            return None
    for _ in range(50):  # the old instance needs a moment to release the port
        time.sleep(0.1)
        try:
            return creer(port, temp)
        except OSError:
            pass
    return None


def inscrire_lanceur():
    """Desktop entry, so the tool shows up in the launcher."""
    base = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
    chemin = pathlib.Path(base) / "applications" / "foulee-rewind.desktop"
    script = str(ICI / "rewind.py").replace("\\", "\\\\").replace('"', '\\"')
    contenu = ("[Desktop Entry]\nType=Application\nName=Foulée Rewind\nComment=Wrapped d'un export Strava\n"
               f'Exec={sys.executable} "{script}" serveur --ouvrir\nIcon=applications-multimedia\n'
               "Terminal=false\nCategories=Utility;\nKeywords=wrapped;rewind;strava;foulee;bilan;\n")
    try:
        chemin.parent.mkdir(parents=True, exist_ok=True)
        if not chemin.exists() or chemin.read_text(encoding="utf-8") != contenu:
            chemin.write_text(contenu, encoding="utf-8")
    except OSError:
        pass


def lancer(port, ouvrir=False):
    adresse = f"http://127.0.0.1:{port}/"
    inscrire_lanceur()
    with tempfile.TemporaryDirectory(prefix="rewind-") as temp:  # archives vanish on exit
        serveur = demarrer(port, temp)
        if serveur is None:
            print(f"Port {port} déjà pris : la page est sans doute ouverte sur {adresse}")
            if ouvrir:
                webbrowser.open(adresse)
            return
        print(f"Page : {adresse} (Ctrl+C pour arrêter)")
        if ouvrir:
            threading.Timer(0.3, webbrowser.open, [adresse]).start()
        try:
            serveur.serve_forever()
        except KeyboardInterrupt:
            pass
        finally:
            serveur.server_close()
