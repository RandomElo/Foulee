"""python3 -m unittest discover -s outils/rewind (fake archive, no network)."""
import datetime as dt
import gzip
import http.client
import io
import json
import math
import os
import pathlib
import struct
import sys
import tempfile
import threading
import unittest
import zipfile

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import rendu
import serveur
import source_strava as S

PIEGE = '</script><img src=x onerror="alert(1)"> & Cie'
METRE = 1 / 111_195  # one metre in degrees of latitude


def points(debut, km, allure=300, rayon=None):
    """(time, lat, lon, hr, metres) every 10 m, on a circle."""
    n = int(km * 100)
    r = rayon or km * 1000 / (2 * math.pi)
    for i in range(n + 1):
        a = 2 * math.pi * i / n
        yield (debut + dt.timedelta(seconds=i * allure / 100), 48 + r * math.sin(a) * METRE,
               2 + r * (1 - math.cos(a)) * METRE * 1.5, 120 + i % 60, i * 10)


def gpx(pts):
    corps = "".join(f'<trkpt lat="{la}" lon="{lo}"><time>{t.isoformat()}Z</time><extensions><hr>{h}</hr></extensions></trkpt>'
                    for t, la, lo, h, _ in pts)
    return f'<?xml version="1.0"?><gpx xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>{corps}</trkseg></trk></gpx>'


def fit(pts):
    champs = [(253, 4, 0x86), (0, 4, 0x85), (1, 4, 0x85), (5, 4, 0x86), (3, 1, 2)]
    corps = bytes([0x40, 0, 0]) + struct.pack("<HB", 20, len(champs)) + b"".join(bytes(c) for c in champs)
    for t, la, lo, h, m in pts:
        e = int(t.replace(tzinfo=dt.timezone.utc).timestamp()) - 631065600
        corps += b"\x00" + struct.pack("<IiiIB", e, int(la * 2**31 / 180), int(lo * 2**31 / 180), m * 100, h)
    return struct.pack("<BBHI4s", 12, 16, 100, len(corps), b".FIT") + corps + b"\x00\x00"


ENTETE = ["Activity ID", "Activity Date", "Activity Name", "Activity Type", "Elapsed Time", "Distance",
          "Activity Gear", "Filename", "Moving Time", "Distance", "Elevation Gain", "Calories"]


def archive(chemin, lignes=None, fichiers=None):
    """Fake export: two years, runs with GPX and FIT streams, strength sessions."""
    fichiers = dict(fichiers or {})
    if lignes is None:
        lignes = []
        for i in range(30):
            jour = dt.datetime(2026, 1, 5, 6, 30) + dt.timedelta(days=i * 7)
            nom = PIEGE if i == 0 else f"Footing {i}"
            chemin_gps = f"activities/{i}.gpx.gz" if i % 2 else f"activities/{i}.fit.gz"
            pts = list(points(jour, 6, allure=300 - i))
            fichiers[chemin_gps] = gzip.compress(gpx(pts).encode() if i % 2 else fit(pts))
            lignes.append([i, f"{jour:%b} {jour.day}, {jour.year}, {jour:%I:%M:%S %p}", nom, "Run", 1900, "6.00",
                           "Quotidiennes", chemin_gps, 1800 - i * 6, "6000.0", 80, 400])
        lignes.append([90, "3 mars 2025 à 18:00:00", "Ancienne sortie", "Course à pied", 3000, "10,00", "", "", 3000, "10000", 50, ""])
        lignes.append([91, "Mar 4, 2026, 5:00:00 PM", "Salle", "Weight Training", 3600, "0", "", "", 3600, "0", 0, 250])
    texte = io.StringIO()
    import csv
    csv.writer(texte).writerows([ENTETE] + lignes)
    with zipfile.ZipFile(chemin, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("activities.csv", texte.getvalue())
        z.writestr("profile.csv", "Athlete ID,First Name,Last Name\n1,Camille,Fictive\n")
        for nom, data in fichiers.items():
            z.writestr(nom, data)


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.zip = pathlib.Path(self.tmp.name) / "export.zip"


class Lecture(Base):
    def test_resume_complet(self):
        archive(self.zip)
        self.assertEqual(S.apercu(self.zip), {"nom": "Camille", "annees": [(2026, 31), (2025, 1)], "defaut": 2026})
        d = S.construire(self.zip, 2026)
        self.assertEqual((d["activites"], d["km"], d["avant"]["km"], d["kcalSur"]), (31, 180, 10, 31))
        self.assertEqual(d["total"]["depuis"], 2025)
        self.assertEqual([t[0] for t in d["temps"]], ["1 km", "5 km"])
        self.assertEqual(len(d["traces"]), 30)
        self.assertEqual(sum(d["muscu"]), 1)
        self.assertEqual(d["chaussures"], [["Quotidiennes", 180]])
        self.assertIsNotNone(d["zones"])
        self.assertIsNone(d["kudos"])
        self.assertEqual(d["serie"], 30)
        self.assertNotIn('"lat"', json.dumps(d))

    def test_plus_gros_mois_sur_la_course_seule(self):
        def seance(i, date, sport, metres):
            return [i, date, "Séance", sport, 3600, f"{metres / 1000:.2f}", "", "", 3600, str(metres), 0, 200]

        archive(self.zip, [seance(1, "Jan 5, 2026, 8:00:00 AM", "Run", 10000), seance(2, "Jan 6, 2026, 8:00:00 AM", "Ride", 40000),
                           seance(3, "Jan 7, 2026, 8:00:00 AM", "Weight Training", 0), seance(4, "Nov 2, 2026, 8:00:00 AM", "Run", 12000)])
        d = S.construire(self.zip, 2026)
        self.assertEqual((d["mois"][0], d["mois"][10], d["moisH"][0]), (10, 12, 1))

    def test_fit_et_gpx_concordent(self):
        pts = list(points(dt.datetime(2026, 1, 1, 8), 6))
        for flux in (S.lire_fit(fit(pts)), S.lire_xml(gpx(pts).encode())):
            self.assertAlmostEqual(flux[-1][1], 6000, delta=30)
            self.assertAlmostEqual(S.meilleur_temps(flux, 5000), 1500, delta=12)

    def test_domicile_masque(self):
        # Out, back past home in the middle, out again: home must never be drawn.
        aller = [i * 10 for i in range(101)]
        ys = aller + aller[::-1] + aller
        pts, cumul = [], 0
        for i, y in enumerate(ys):
            cumul = i * 10
            pts.append((i, cumul, None, 48 + y * METRE, 2 + (i // 101) * 20 * METRE))
        segments = S.segments_visibles(pts)
        self.assertGreater(len(segments), 1)
        for lat, lon in (p for s in segments for p in s):
            for bout in (pts[0], pts[-1]):
                self.assertGreaterEqual(S._haversine(lat, lon, bout[3], bout[4]), 300)
        self.assertIsNone(S.trace_masquee(pts[:50]))  # 490 m: nothing left

    def test_faux_depart_et_trou(self):
        base = [(i, i * 10, None, 48 + i * 10 * METRE, 2.0) for i in range(201)]
        self.assertEqual(S.segments_visibles([(0, 0, None, 48.05, 2.0)] + base[1:]), [])
        # Two points either side of home are never joined across it.
        a, b, maison = (48 - 400 * METRE, 2.0), (48 + 400 * METRE, 2.0), (48.0, 2.0)
        self.assertEqual(S._couper([a, b], [maison], 300), [])

    def test_saut_gps_sans_record(self):
        pts = [(i * 3, i * 10 + (500 if i > 100 else 0), None, None, None) for i in range(301)]
        self.assertAlmostEqual(S.meilleur_temps(pts, 1000), 300, delta=1)
        self.assertEqual(S.sport_de("Patinage sur glace"), "Patinage sur glace")

    def test_dates(self):
        for t in ("Jan 5, 2026, 7:12:33 PM", "5 janv. 2026 à 19:12:33", "2026-01-05 19:12:33"):
            self.assertEqual(S.lire_date(t), dt.datetime(2026, 1, 5, 19, 12, 33, tzinfo=dt.timezone.utc), t)


class Masque(Base):
    """A missing or hidden figure leaves its slide out: never a zero, never a made-up hour."""

    def lignes(self, date="Mar {j}, 2026", heure="", km="5.00", secondes=1800, dplus="", kcal=""):
        return [[j, date.format(j=j) + heure, f"Sortie {j}", "Run", secondes, km, "", "", secondes, "", dplus, kcal] for j in (2, 9, 16)]

    def test_annee_par_defaut(self):
        jour = dt.date(2027, 1, 1)
        self.assertEqual(S.annee_par_defaut([(2027, 5), (2026, 80)], jour), 2026)
        self.assertEqual(S.annee_par_defaut([(2027, 5)], jour), 2027)
        self.assertEqual(S.annee_par_defaut([(2027, 5), (2026, 1), (2025, 9)], jour), 2025)
        self.assertEqual(S.annee_par_defaut([(2027, 5), (2026, 80)], dt.date(2027, 2, 1)), 2027)

    def test_csv_seul(self):
        archive(self.zip)
        seul = pathlib.Path(self.tmp.name) / "activities.csv"
        seul.write_bytes(zipfile.ZipFile(self.zip).read("activities.csv"))
        self.assertEqual(S.apercu(seul)["annees"], [(2026, 31), (2025, 1)])
        d = S.construire(seul, 2026)
        self.assertEqual((d["nom"], d["activites"], d["km"], d["temps"], d["zones"], d["traces"]), ("Toi", 31, 180, [], None, []))
        self.assertIn("Toi", rendu.rendre(d))

    def test_total_arrete_a_l_annee(self):
        archive(self.zip)
        self.assertEqual(S.construire(self.zip, 2025)["total"]["act"], 1)

    def test_heure_masquee_ou_absente(self):
        for heure in ("", ", 12:00:00 AM"):
            archive(self.zip, self.lignes(heure=heure))
            d = S.construire(self.zip, 2026)
            self.assertEqual((d["activites"], d["creneau"], d["creneauPct"]), (3, None, None), heure)
            self.assertEqual(d["joursActifs"], ["03-02", "03-09", "03-16"])
            self.assertNotIn(d["profil"][0], ("Lève-tôt", "Oiseau de nuit"))
        self.assertEqual(S.lire_date("2026-03-02").hour, 0)
        self.assertEqual(S.lire_date("2 mars 2026").day, 2)

    def test_chiffres_absents(self):
        archive(self.zip, self.lignes(heure=", 8:00:00 AM", km="", secondes=""))
        d = S.construire(self.zip, 2026)
        self.assertEqual((d["km"], d["h"], d["dplus"], d["kcal"], d["zones"]), (0, 0, 0, 0, None))
        self.assertEqual((d["records"], d["temps"], d["traces"], d["chaussures"], d["muscu"]), ([], [], [], [], None))
        self.assertEqual(d["sports"][0][2], "")

    def test_envoi_du_csv_seul(self):
        self.assertTrue(S._est_csv(self.ecrit(b"Activity Date,Activity Type\n")))
        self.assertFalse(S._est_csv(self.ecrit(b"pas un zip")))

    def ecrit(self, data):
        self.zip.write_bytes(data)
        return self.zip


class Hostile(Base):
    def test_pas_un_export(self):
        self.zip.write_bytes(b"pas un zip")
        with self.assertRaises(S.ArchiveInvalide):
            S.apercu(self.zip)
        with zipfile.ZipFile(self.zip, "w") as z:
            z.writestr("../../evasion.txt", "x")
        with self.assertRaises(S.ArchiveInvalide):
            S.apercu(self.zip)

    def test_bombe_et_entites(self):
        archive(self.zip)
        vieux, S.MAX_CSV = S.MAX_CSV, 100
        try:
            with self.assertRaises(S.ArchiveInvalide):
                S.apercu(self.zip)
        finally:
            S.MAX_CSV = vieux
        self.assertEqual(S.lire_xml(b'<!DOCTYPE x [<!ENTITY a "aaaa">]><gpx>&a;</gpx>'), [])
        self.assertEqual(S.lire_fit(fit(list(points(dt.datetime(2026, 1, 1), 1)))[:40]).__class__, list)

    def test_echappement(self):
        archive(self.zip)
        d = S.construire(self.zip, 2026, nom="<b>x")
        html = rendu.rendre(d)
        self.assertNotIn("</script><img", html)
        self.assertNotIn("<b>x", html)
        self.assertEqual(html.count("</script>"), 2)
        self.assertNotIn("__DONNEES__", html)


class Calories(Base):
    def test_toutes_les_activites_comptent(self):
        lignes = [[1, "Mar 2, 2026", "Lu", "Run", 3000, "10.00", "", "", 3000, "10000", "", "650"],
                  [2, "Mar 9, 2026", "Estimé", "Run", 3000, "10.00", "", "", 3000, "10000", "", ""],
                  [3, "Mar 16, 2026", "Salle", "Weight Training", 3600, "0", "", "", 3600, "", "", ""],
                  [4, "Mar 23, 2026", "Rien", "Workout", 0, "0", "", "", 0, "", "", ""]]
        archive(self.zip, lignes)
        d = S.construire(self.zip, 2026)
        # 650 read, 10 km x 70 kg, MET 5 x 70 kg x 1 h; nothing to start from for the last one
        self.assertEqual((d["kcal"], d["kcalSur"], d["kcalEstimees"]), (1700, 3, 2))
        archive(self.zip, lignes, {"profile.csv": "First Name,Weight\nCamille,60\n"})
        self.assertEqual(S.construire(self.zip, 2026)["kcal"], 1550)


class Contrat(Base):
    """contrat.json says what the template reads: the app and this tool must both respect it."""
    CONTRAT = json.loads(pathlib.Path(__file__).with_name("contrat.json").read_text(encoding="utf-8"))
    TYPES = {"string": str, "int": int, "bool": bool, "array": list, "object": dict}

    def verifier(self, d):
        for cle, valeur in d.items():
            self.assertIn(cle, self.CONTRAT["types"])
            if valeur is not None:
                self.assertIsInstance(valeur, self.TYPES[self.CONTRAT["types"][cle]], cle)
        self.assertLessEqual(set(self.CONTRAT["requis"]), {k for k, v in d.items() if v is not None})

    def test_jeux_et_outil(self):
        self.assertEqual(set(self.CONTRAT["complet"]), set(self.CONTRAT["types"]))
        for jeu in ("complet", "minimal"):
            self.verifier(self.CONTRAT[jeu])
            self.assertNotRegex(rendu.rendre(self.CONTRAT[jeu]), "__(DONNEES|CSP_SCRIPT)__")
        archive(self.zip)
        self.verifier(S.construire(self.zip, 2026))

    def test_aucune_seance_en_dur(self):
        self.assertNotRegex(rendu.GABARIT.read_text(encoding="utf-8"), r"\d × \(?\d+ (?:×|m)")


class Serveur(Base):
    def setUp(self):
        super().setUp()
        os.environ["XDG_DATA_HOME"] = self.tmp.name
        self.addCleanup(os.environ.pop, "XDG_DATA_HOME")
        self.s = serveur.creer(0, self.tmp.name)
        threading.Thread(target=self.s.serve_forever, daemon=True).start()
        self.addCleanup(self.s.server_close)
        self.addCleanup(self.s.shutdown)

    def appel(self, methode, url, corps=None, **entetes):
        c = http.client.HTTPConnection("127.0.0.1", self.s.server_address[1], timeout=30)
        c.request(methode, url, corps, entetes)
        r = c.getresponse()
        data = r.read()
        c.close()
        return r, data

    def test_refus(self):
        port = self.s.server_address[1]
        self.assertEqual(self.appel("GET", "/", Host="attaquant.example")[0].status, 421)
        self.assertEqual(self.appel("POST", "/importer", b"x")[0].status, 403)
        self.assertEqual(self.appel("POST", "/importer", b"x", **{"X-Rewind": "1", "Origin": "http://ailleurs"})[0].status, 403)
        r, _ = self.appel("GET", "/", Host=f"localhost:{port}")
        self.assertEqual(r.status, 200)
        self.assertIsNone(r.getheader("Access-Control-Allow-Origin"))

    def test_parcours(self):
        archive(self.zip)
        h = {"X-Rewind": "1"}
        r, data = self.appel("POST", "/importer", self.zip.read_bytes(), **h)
        self.assertEqual(r.status, 200, data)
        ident = json.loads(data)["id"]
        self.assertEqual(self.appel("POST", f"/generer?id={ident}&annee=2026", **h)[0].status, 202)
        for _ in range(300):
            etat = json.loads(self.appel("GET", f"/etat?id={ident}")[1])
            if etat["etat"] != "calcul":
                break
            threading.Event().wait(0.1)
        self.assertEqual(etat["etat"], "pret", etat)
        self.assertIn(b"Camille", self.appel("GET", f"/resume?id={ident}")[1])
        noms = json.loads(self.appel("GET", "/resumes")[1])["resumes"]
        self.assertEqual(len(noms), 1)
        self.assertEqual(self.appel("POST", "/supprimer?fichier=..%2Fexport.zip", **h)[0].status, 404)
        self.assertEqual(self.appel("POST", f"/supprimer?fichier={noms[0]}", **h)[0].status, 200)
        self.assertEqual(json.loads(self.appel("GET", "/resumes")[1])["resumes"], [])
        self.assertEqual(list(pathlib.Path(self.tmp.name).glob(f"{ident}.zip")), [])


class Relance(unittest.TestCase):
    def occuper(self, classe):
        s = serveur.creer(0, tempfile.gettempdir())
        s.RequestHandlerClass = classe
        fil = threading.Thread(target=s.serve_forever, daemon=True)
        fil.start()

        def fermer():
            s.shutdown()
            s.server_close()
        self.addCleanup(fermer)
        return s, fil

    def test_ancienne_instance_remplacee(self):
        class Ancienne(serveur.Page):
            def do_GET(self):
                self.envoyer(404, {"message": "introuvable"})

        s, fil = self.occuper(Ancienne)
        port = s.server_address[1]
        threading.Thread(target=lambda: (fil.join(), s.server_close()), daemon=True).start()
        with tempfile.TemporaryDirectory() as temp:
            nouveau = serveur.demarrer(port, temp)
            self.assertIsNotNone(nouveau)
            nouveau.server_close()

    def test_instance_a_jour_ou_autre_programme_conserves(self):
        class Autre(serveur.Page):
            server_version = "autre"

            def do_GET(self):
                self.envoyer(404, {})

            def do_POST(self):
                raise AssertionError("aucune demande attendue")

        for classe in (serveur.Page, Autre):
            s, fil = self.occuper(classe)
            self.assertFalse(serveur.remplacer(s.server_address[1]), classe)
            self.assertTrue(fil.is_alive())


if __name__ == "__main__":
    unittest.main()
