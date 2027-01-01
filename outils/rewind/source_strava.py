"""Reads a Strava bulk export (.zip, or its activities.csv alone) and returns the JSON-ready data of one year.

The archive is untrusted: nothing is extracted to disk, every member is read in
memory with a size cap, XML with a DTD is refused. No network access.
Another source only has to produce the same dictionary as `construire`.
"""
import csv
import datetime as dt
import gzip
import io
import math
import re
import struct
import unicodedata
import zipfile
from zoneinfo import ZoneInfo
import xml.etree.ElementTree as ET

MAX_MEMBRES = 100_000
MAX_CSV = 50 * 2**20
MAX_FICHIER = 64 * 2**20
MAX_TOTAL = 3 * 2**30
MAX_LIGNES = 100_000
MAX_POINTS = 200_000
ROGNE_M = 300
TROU_M = 200


class ArchiveInvalide(ValueError):
    pass


# ---------- Safe reading ----------
def _lire_borne(flux, maxi):
    data = flux.read(maxi + 1)
    if len(data) > maxi:
        raise ArchiveInvalide("fichier trop gros dans l'archive")
    return data


def _est_csv(chemin):
    """A plain text file whose first line looks like a CSV header (a zip starts with "PK")."""
    try:
        with open(chemin, "rb") as flux:
            debut = flux.read(4096)
    except OSError:
        return False
    return not debut.startswith(b"PK") and b"\x00" not in debut and b"," in debut.split(b"\n", 1)[0]


class Archive:
    def __init__(self, chemin):
        self.lu = 0
        self.csv = None
        if _est_csv(chemin):
            self.csv, self.zip, self.membres, self.racine = chemin, None, {}, ""
            return
        try:
            self.zip = zipfile.ZipFile(chemin)
        except Exception as e:  # bad zip, unknown version, broken member names
            raise ArchiveInvalide("ce fichier n'est pas une archive .zip lisible") from e
        infos = self.zip.infolist()
        if len(infos) > MAX_MEMBRES:
            raise ArchiveInvalide("archive avec trop de fichiers")
        self.membres = {i.filename: i for i in infos if not i.is_dir()}
        # The export may be re-zipped inside a folder: locate activities.csv.
        pistes = sorted((n for n in self.membres if n.rsplit("/", 1)[-1] == "activities.csv"), key=len)
        if not pistes:
            raise ArchiveInvalide("activities.csv absent : ce n'est pas un export Strava")
        self.racine = pistes[0][: -len("activities.csv")]

    def lire(self, nom, maxi=MAX_FICHIER):
        if self.csv is not None:
            if nom != "activities.csv":
                return None
            with open(self.csv, "rb") as flux:
                return _lire_borne(flux, maxi)
        info = self.membres.get(self.racine + nom)
        if info is None:
            return None
        if info.file_size > maxi:
            raise ArchiveInvalide("fichier trop gros dans l'archive")
        try:
            with self.zip.open(info) as flux:
                data = _lire_borne(flux, maxi)
            if nom.endswith(".gz"):
                data = _lire_borne(gzip.GzipFile(fileobj=io.BytesIO(data)), maxi)
        except ArchiveInvalide:
            self.lu += maxi  # refused bytes still count, or a bomb could be replayed
            raise
        except Exception as e:  # corrupted or encrypted member
            raise ArchiveInvalide("fichier illisible dans l'archive") from e
        self.lu += len(data)
        if self.lu > MAX_TOTAL:
            raise ArchiveInvalide("archive trop volumineuse une fois décompressée")
        return data


# ---------- CSV ----------
def _cle(s):
    s = unicodedata.normalize("NFD", s.replace("\u2019", "'"))
    return "".join(c for c in s if not unicodedata.combining(c)).strip().lower()


COLONNES = {
    "date": ["activity date", "date de l'activite"],
    "nom": ["activity name", "nom de l'activite"],
    "type": ["activity type", "type d'activite"],
    "duree": ["elapsed time", "temps ecoule"],
    "mouvement": ["moving time", "duree de deplacement", "temps de deplacement"],
    "distance": ["distance"],
    "dplus": ["elevation gain", "denivele positif"],
    "kcal": ["calories"],
    "materiel": ["activity gear", "materiel pour l'activite", "equipement de l'activite"],
    "fichier": ["filename", "nom du fichier"],
}

MOIS_TEXTE = {
    "jan": 1, "feb": 2, "mar": 3, "apr": 4, "may": 5, "jun": 6, "jul": 7, "aug": 8, "sep": 9, "oct": 10, "nov": 11, "dec": 12,
    "janv": 1, "fevr": 2, "mars": 3, "avr": 4, "mai": 5, "juin": 6, "juil": 7, "aout": 8, "sept": 9,
    "janvier": 1, "fevrier": 2, "avril": 4, "juillet": 7, "septembre": 9, "octobre": 10, "novembre": 11, "decembre": 12,
}


def lire_date(texte):
    """UTC datetime from the English, French or ISO forms of the export."""
    t = _cle(texte).replace("\u202f", " ").replace("\xa0", " ")
    try:
        m = re.match(r"(\d{4})-(\d\d)-(\d\d)(?:[ t](\d\d):(\d\d):(\d\d))?", t)
        if m:
            return dt.datetime(*(int(g or 0) for g in m.groups()), tzinfo=dt.timezone.utc)
        m = re.match(r"([a-z]+)\.? (\d{1,2}), (\d{4}),?(?: (\d{1,2}):(\d\d):(\d\d) ?([ap]m)?)?", t)
        if m:
            mois, j, a, h, mn, s, ap = m.groups()
        else:
            m = re.match(r"(\d{1,2}) ([a-z]+)\.? (\d{4})(?:(?:,| a)? (\d{1,2}):(\d\d):(\d\d))?", t)
            if not m:
                return None
            j, mois, a, h, mn, s = m.groups()
            ap = None
        h, mn, s = int(h or 0), mn or 0, s or 0
        if ap:
            h = h % 12 + (12 if ap == "pm" else 0)
        n = MOIS_TEXTE.get(mois) or MOIS_TEXTE.get(mois[:3])
        return dt.datetime(int(a), n, int(j), h, int(mn), int(s), tzinfo=dt.timezone.utc) if n else None
    except (ValueError, TypeError):
        return None


def nombre(texte):
    t = (texte or "").replace("\xa0", "").replace("\u202f", "").replace(" ", "")
    if "," in t:
        t = t.replace(",", "") if "." in t else t.replace(",", ".")
    try:
        v = float(t)
    except ValueError:
        return 0.0
    return v if math.isfinite(v) and 0 <= v < 1e9 else 0.0


def propre(texte, maxi=60):
    """Single line, no control characters (they would break the SVG export)."""
    t = "".join(c for c in (texte or "") if unicodedata.category(c)[0] != "C" or c == "\u200d")
    t = " ".join(t.split())
    return t if len(t) <= maxi else t[: maxi - 1] + "…"


SPORTS = [
    (("run", "course a pied", "trail", "course virtuelle", "tapis"), "Course à pied"),
    (("weight", "musculation", "poids", "workout", "entrainement", "crossfit"), "Musculation"),
    (("ride", "velo", "cycl"), "Vélo"),
    (("swim", "natation", "nage"), "Natation"),
    (("hike", "randonnee"), "Randonnée"),
    (("walk", "marche"), "Marche"),
    (("ski",), "Ski"),
]


def sport_de(type_brut):
    t = _cle(type_brut)
    for mots, nom in SPORTS:
        if any(re.search(r"\b" + m, t) for m in mots):
            return nom
    return propre(type_brut, 24) or "Autre"


def lire_activites(archive, fuseau):
    brut = archive.lire("activities.csv", MAX_CSV)
    csv.field_size_limit(2**20)
    lignes = csv.reader(io.StringIO(brut.decode("utf-8-sig", errors="replace"), newline=""))
    try:
        entete = [_cle(c) for c in next(lignes, [])]
        # Some headers appear twice: the later "distance" is in metres, the first in km.
        idx = {cle: [i for i, c in enumerate(entete) if c in noms] for cle, noms in COLONNES.items()}
        if not idx["date"] or not idx["type"]:
            raise ArchiveInvalide("colonnes de activities.csv non reconnues (date, type)")
        activites = []
        for n, ligne in enumerate(lignes):
            if n >= MAX_LIGNES:
                raise ArchiveInvalide("activities.csv trop long")

            def val(cle, rang=0):
                ks = idx[cle]
                return ligne[ks[rang]] if ks and ks[rang] < len(ligne) else ""

            date = lire_date(val("date"))
            if not date or not 1990 <= date.year <= 2100:
                continue
            # A masked start time is written midnight: the day is kept as it is, and no hour is told
            connue = (date.hour, date.minute) != (0, 0)
            metres = nombre(val("distance", -1)) if len(idx["distance"]) > 1 else nombre(val("distance")) * 1000
            duree = nombre(val("duree"))
            activites.append({
                "date": date.astimezone(fuseau) if connue else date.replace(tzinfo=fuseau),
                "heure": connue,
                "nom": propre(val("nom")) or "Sans titre",
                "sport": sport_de(val("type")),
                "m": metres,
                "s": nombre(val("mouvement")) or duree,
                "dplus": nombre(val("dplus")),
                "kcal": nombre(val("kcal")),
                "materiel": propre(val("materiel"), 28),
                "fichier": val("fichier").strip(),
            })
    except csv.Error as e:
        raise ArchiveInvalide("activities.csv illisible") from e
    if not activites:
        raise ArchiveInvalide("aucune activité datée dans activities.csv")
    return activites


def _profil_athlete(archive, noms):
    """One column of profile.csv, empty when absent."""
    brut = archive.lire("profile.csv", MAX_CSV)
    if not brut:
        return ""
    try:
        lignes = list(csv.reader(io.StringIO(brut.decode("utf-8-sig", errors="replace"), newline="")))[:2]
    except csv.Error:
        return ""
    if len(lignes) < 2:
        return ""
    for i, c in enumerate(lignes[0]):
        if _cle(c) in noms and i < len(lignes[1]):
            return lignes[1][i]
    return ""


def nom_athlete(archive):
    return propre(_profil_athlete(archive, ("first name", "prenom")), 20)


# ---------- Calories ----------
POIDS_DEFAUT = 70.0
# Same figures as the Android app (domain/Energy.kt): running is 1 kcal per kg and km, the rest MET x weight x hours.
MET = {"Course à pied": 9.8, "Musculation": 5.0, "Vélo": 7.5, "Marche": 3.5, "Randonnée": 6.0, "Natation": 7.0}


def poids_athlete(archive):
    poids = nombre(_profil_athlete(archive, ("weight", "poids")))
    return poids if 30 <= poids <= 250 else POIDS_DEFAUT


def estime_kcal(a, poids):
    """0 when there is neither a distance (run) nor a duration to start from."""
    if a["sport"] == "Course à pied" and a["m"]:
        return poids * a["m"] / 1000
    return MET.get(a["sport"], 5.0) * poids * a["s"] / 3600


# ---------- GPS streams: list of (seconds, cumulated metres, heart rate or None, lat, lon) ----------
def _haversine(a, b, c, d):
    p, q = math.radians(a), math.radians(c)
    h = math.sin((q - p) / 2) ** 2 + math.cos(p) * math.cos(q) * math.sin(math.radians(d - b) / 2) ** 2
    return 12_742_000 * math.asin(min(1.0, math.sqrt(h)))


def _points(bruts):
    """bruts: (epoch or None, distance or None, hr, lat, lon) -> cumulated stream."""
    res, cumul, prec, t0 = [], 0.0, None, None
    for t, d, hr, lat, lon in bruts[:MAX_POINTS]:
        if lat is not None and not (-90 <= lat <= 90 and -180 <= lon <= 180):
            lat = lon = None
        if d is not None and math.isfinite(d):
            cumul = max(cumul, d)
        elif lat is not None and prec:
            cumul += _haversine(*prec, lat, lon)
        if lat is not None:
            prec = (lat, lon)
        if t is not None and t0 is None:
            t0 = t
        res.append((None if t is None else t - t0, cumul, hr, lat, lon))
    return res


def _flottant(s):
    try:
        v = float(s)
    except (TypeError, ValueError):
        return None
    return v if math.isfinite(v) else None


def _epoque(s):
    try:
        d = dt.datetime.fromisoformat(s.strip().replace("Z", "+00:00"))
    except (ValueError, AttributeError):
        return None
    return (d if d.tzinfo else d.replace(tzinfo=dt.timezone.utc)).timestamp()


def lire_xml(data):
    data = data.lstrip()
    if b"\x00" in data[:200] or b"<!DOCTYPE" in data or b"<!ENTITY" in data:
        return []
    try:
        racine = ET.fromstring(data)
    except (ET.ParseError, ValueError, LookupError):
        return []
    local = lambda e: e.tag.rsplit("}", 1)[-1]
    bruts = []
    for e in racine.iter():
        nom = local(e)
        if nom not in ("trkpt", "Trackpoint"):
            continue
        t = d = hr = None
        lat, lon = _flottant(e.get("lat")), _flottant(e.get("lon"))
        for f in e.iter():
            n = local(f)
            if f is not e and n in ("trkpt", "Trackpoint"):
                return []  # nested points: hostile file, quadratic to walk
            if n in ("time", "Time"):
                t = _epoque(f.text)
            elif n == "DistanceMeters":
                d = _flottant(f.text)
            elif n == "hr":
                hr = _flottant(f.text)
            elif n == "HeartRateBpm":
                hr = next((_flottant(v.text) for v in f), None)
            elif n == "LatitudeDegrees":
                lat = _flottant(f.text)
            elif n == "LongitudeDegrees":
                lon = _flottant(f.text)
        if lat is None or lon is None:
            lat = lon = None
        bruts.append((t, d, hr, lat, lon))
        if len(bruts) >= MAX_POINTS:
            break
    return _points(bruts)


def lire_fit(data):
    """Minimal FIT decoder: only the `record` messages (global number 20)."""
    if len(data) < 14 or data[8:12] != b".FIT":
        return []
    pos = data[0]
    fin = min(len(data), pos + struct.unpack_from("<I", data, 4)[0])
    definitions, bruts, dernier = {}, [], 0
    try:
        while pos < fin and len(bruts) < MAX_POINTS:
            entete = data[pos]
            pos += 1
            decalage = None
            if entete & 0x80:
                local, decalage = (entete >> 5) & 3, entete & 0x1F
            else:
                local = entete & 0x0F
                if entete & 0x40:
                    ordre = ">" if data[pos + 1] else "<"
                    glob = struct.unpack_from(ordre + "H", data, pos + 2)[0]
                    n = data[pos + 4]
                    pos += 5
                    champs = [(data[pos + 3 * i], data[pos + 3 * i + 1]) for i in range(n)]
                    pos += 3 * n
                    extra = 0
                    if entete & 0x20:
                        nd = data[pos]
                        extra = sum(data[pos + 2 + 3 * i] for i in range(nd))
                        pos += 1 + 3 * nd
                    definitions[local] = (ordre, glob, champs, extra)
                    continue
            ordre, glob, champs, extra = definitions[local]
            v = {}
            for num, taille in champs:
                if num == 253 and taille == 4:
                    v[num] = struct.unpack_from(ordre + "I", data, pos)[0]
                elif glob == 20:
                    if num in (0, 1) and taille == 4:
                        x = struct.unpack_from(ordre + "i", data, pos)[0]
                        if x != 0x7FFFFFFF:
                            v[num] = x * 180 / 2**31
                    elif num == 5 and taille == 4:
                        x = struct.unpack_from(ordre + "I", data, pos)[0]
                        if x != 0xFFFFFFFF:
                            v[num] = x / 100
                    elif num == 3 and taille == 1 and data[pos] != 0xFF:
                        v[num] = data[pos]
                pos += taille
            pos += extra
            if 253 in v:
                dernier = v[253]
            elif decalage is not None:
                dernier += (decalage - dernier) & 0x1F
            if glob == 20:
                gps = 0 in v and 1 in v
                bruts.append((dernier or None, v.get(5), v.get(3), v[0] if gps else None, v[1] if gps else None))
    except (IndexError, KeyError, struct.error):
        pass  # truncated file: keep what was read
    return _points(bruts)


def lire_trace(archive, fichier):
    nom = fichier.lower()
    nom = nom[:-3] if nom.endswith(".gz") else nom
    if not nom.endswith((".fit", ".gpx", ".tcx")):
        return []
    try:
        data = archive.lire(fichier)
    except ArchiveInvalide:
        if archive.lu > MAX_TOTAL:
            raise
        return []  # one bad file does not cancel the whole year
    if not data:
        return []
    return lire_fit(data) if nom.endswith(".fit") else lire_xml(data)


# ---------- Computations ----------
def meilleur_temps(pts, cible):
    """Fastest time (s) over `cible` metres anywhere in the stream."""
    p = [(t, d) for t, d, *_ in pts if t is not None]
    mieux, i, saut = None, 0, 0
    for j, (t, d) in enumerate(p):
        if j and d - p[j - 1][1] > max(30, 12 * (t - p[j - 1][0])):
            saut = j  # GPS jump: no window may contain it
        depart = d - cible
        if depart < p[0][1]:
            continue
        while p[i + 1][1] <= depart:
            i += 1
        if saut > i:
            continue
        (ta, da), (tb, db) = p[i], p[i + 1]
        t0 = ta + (tb - ta) * (depart - da) / (db - da)
        duree = t - t0
        if duree > cible / 8 and (mieux is None or duree < mieux):  # > 8 m/s is a GPS jump
            mieux = duree
    return mieux


def _distance_corde(p, a, b):
    """Metres from `p` to the straight line drawn between `a` and `b` (local flat projection)."""
    k = math.cos(math.radians(p[0]))
    ax, ay, bx, by = (a[1] - p[1]) * k, a[0] - p[0], (b[1] - p[1]) * k, b[0] - p[0]
    dx, dy = bx - ax, by - ay
    u = max(0.0, min(1.0, -(ax * dx + ay * dy) / (dx * dx + dy * dy))) if dx or dy else 0.0
    return math.hypot(ax + u * dx, ay + u * dy) * 111_195


def _couper(segment, bouts, rogne):
    """Splits a segment wherever a drawn chord would be long or cross a hidden area."""
    res = [[segment[0]]]
    for a, b in zip(segment, segment[1:]):
        if _haversine(*a, *b) > TROU_M or any(_distance_corde(c, a, b) < rogne * 0.9 for c in bouts):
            res.append([])
        res[-1].append(b)
    return [s for s in res if len(s) > 1]


def segments_visibles(pts, rogne=ROGNE_M):
    """(lat, lon) runs that may be drawn: the first and last `rogne` metres are removed,
    as well as every later pass within `rogne` metres of the start or the finish.
    A trace with a GPS jump is not drawn at all: its real start cannot be trusted."""
    gps = [(t, d, lat, lon) for t, d, _, lat, lon in pts if lat is not None and (abs(lat) > 0.01 or abs(lon) > 0.01)]
    if len(gps) < 3:
        return []
    for (ta, _, a, b), (tb, _, c, e) in zip(gps, gps[1:]):
        pas = _haversine(a, b, c, e)
        if pas > 100 and (ta is None or tb is None or pas > 25 * (tb - ta)):
            return []
    d0, d1 = gps[0][1], gps[-1][1]
    bouts = [gps[0][2:], gps[-1][2:]]
    segments, seg = [], []
    for _, d, lat, lon in gps:
        visible = d - d0 >= rogne and d1 - d >= rogne and all(_haversine(lat, lon, *b) >= rogne for b in bouts)
        if visible:
            seg.append((lat, lon))
        elif seg:
            segments.append(seg)
            seg = []
    if seg:
        segments.append(seg)
    return [s for brut in segments for s in _couper(brut, bouts, rogne)]


def trace_masquee(pts, rogne=ROGNE_M):
    """Visible segments normalised to [-1, 1]: no coordinate leaves this module."""
    segments = segments_visibles(pts, rogne)
    total = sum(len(s) for s in segments)
    if total < 8:
        return None
    pas = max(1, total // 120)
    bouts = [p[3:] for p in pts if p[3] is not None and (abs(p[3]) > 0.01 or abs(p[4]) > 0.01)]
    segments = [c for s in segments if len(s[::pas]) > 1 for c in _couper(s[::pas], [bouts[0], bouts[-1]], rogne)]
    tous = [p for s in segments for p in s]
    if not tous:
        return None
    k = math.cos(math.radians(tous[0][0]))
    xs, ys = [lon * k for _, lon in tous], [-lat for lat, _ in tous]
    cx, cy = (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2
    r = max(max(xs) - min(xs), max(ys) - min(ys)) / 2
    if not r:
        return None
    return [[[round((lon * k - cx) / r, 3), round((-lat - cy) / r, 3)] for lat, lon in s] for s in segments]


def chrono(s):
    s = round(s)
    h, m, sec = s // 3600, s % 3600 // 60, s % 60
    return f"{h}:{m:02}:{sec:02}" if h else f"{m}:{sec:02}"


MOIS_COURT = ["janv", "févr", "mars", "avr", "mai", "juin", "juil", "août", "sept", "oct", "nov", "déc"]
JOURS = ["lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche"]
DISTANCES = [("1 km", 1000), ("5 km", 5000), ("10 km", 10000), ("Semi", 21097.5)]


def jour_court(d):
    return f"{d.day} {MOIS_COURT[d.month - 1]}"


def _totaux(acts):
    return {
        "activites": len(acts),
        "km": round(sum(a["m"] for a in acts) / 1000),
        "h": round(sum(a["s"] for a in acts) / 3600),
        "jours": len({a["date"].date() for a in acts}),
        "dplus": round(sum(a["dplus"] for a in acts)),
    }


def _serie(acts):
    lundis = sorted({a["date"].date() - dt.timedelta(days=a["date"].weekday()) for a in acts})
    mieux = cours = 0
    prec = None
    for lundi in lundis:
        cours = cours + 1 if prec and (lundi - prec).days == 7 else 1
        mieux, prec = max(mieux, cours), lundi
    return mieux


def _records(acts):
    res = []
    avec = [a for a in acts if a["m"] >= 100]
    if avec:
        a = max(avec, key=lambda a: a["m"])
        res.append(["Sortie la plus longue", f"{a['m'] / 1000:.1f} km".replace(".", ",").replace(",0 km", " km"), jour_court(a["date"])])
    course = [a for a in acts if a["sport"] == "Course à pied" and a["m"] >= 5000 and a["s"] > a["m"] / 8]
    if course:
        a = min(course, key=lambda a: a["s"] / a["m"])
        res.append(["Meilleure allure (5 km et plus)", f"{chrono(a['s'] / a['m'] * 1000)} /km",
                    f"{round(a['m'] / 1000)} km · {jour_court(a['date'])}"])
    if avec:
        semaines = {}
        for a in avec:
            lundi = a["date"].date() - dt.timedelta(days=a["date"].weekday())
            semaines[lundi] = semaines.get(lundi, 0) + a["m"]
        lundi = max(semaines, key=semaines.get)
        res.append(["Plus grosse semaine", f"{round(semaines[lundi] / 1000)} km", f"Semaine du {jour_court(lundi)}"])
    monte = max(acts, key=lambda a: a["dplus"])
    if monte["dplus"] >= 1:
        res.append(["Le plus de dénivelé", f"{round(monte['dplus'])} m", jour_court(monte["date"])])
    return res


def _profil(d, acts):
    matin = sum(a["heure"] and a["date"].hour < 9 for a in acts) / len(acts)
    soir = sum(a["heure"] and a["date"].hour >= 19 for a in acts) / len(acts)
    if d["serie"] >= 20:
        return ["Métronome", f"{d['serie']} semaines d'affilée sans rien lâcher."]
    if d["km"] and d["dplus"] / d["km"] >= 20:
        return ["Chamois", f"{round(d['dplus'] / d['km'])} m grimpés à chaque kilomètre."]
    if matin >= 0.5:
        return ["Lève-tôt", f"{round(matin * 100)} % de tes activités avant 9 h."]
    if soir >= 0.4:
        return ["Oiseau de nuit", f"{round(soir * 100)} % de tes activités après 19 h."]
    if len([s for s in d["sports"] if s[1] >= 5]) >= 3:
        return ["Touche-à-tout", "Au moins trois sports pratiqués pour de vrai."]
    return ["Fidèle au poste", f"{d['activites']} activités au compteur."]


# ---------- Entry points ----------
def annee_par_defaut(annees, aujourdhui=None):
    """Same rule as the app: in January, the year that just ended. `annees`: (year, count), latest first."""
    jour = aujourdhui or dt.date.today()
    voulue = jour.year - 1 if jour.month == 1 else jour.year
    assez = [a for a, n in annees if n >= 3] or [a for a, _ in annees]
    return next((a for a in assez if a <= voulue), assez[0])


def apercu(chemin, fuseau="Europe/Paris"):
    """Years available and first name, from the CSV only (fast)."""
    archive = Archive(chemin)
    acts = lire_activites(archive, ZoneInfo(fuseau))
    annees = {}
    for a in acts:
        annees[a["date"].year] = annees.get(a["date"].year, 0) + 1
    triees = sorted(annees.items(), reverse=True)
    return {"nom": nom_athlete(archive), "annees": triees, "defaut": annee_par_defaut(triees)}


def construire(chemin, annee, nom="", fuseau="Europe/Paris", avancement=lambda fait, total: None):
    archive = Archive(chemin)
    toutes = lire_activites(archive, ZoneInfo(fuseau))
    acts = sorted((a for a in toutes if a["date"].year == annee), key=lambda a: a["date"])
    if not acts:
        raise ArchiveInvalide(f"aucune activité en {annee}")

    d = {"nom": propre(nom, 20) or nom_athlete(archive) or "Toi", "an": annee, **_totaux(acts)}
    avant = [a for a in toutes if a["date"].year == annee - 1]
    d["avant"] = _totaux(avant) if avant else None
    poids = poids_athlete(archive)
    kcal = [(a["kcal"], False) if a["kcal"] else (estime_kcal(a, poids), True) for a in acts]
    kcal = [(k, estimee) for k, estimee in kcal if k]
    d["kcal"], d["kcalSur"] = round(sum(k for k, _ in kcal)), len(kcal)
    d["kcalEstimees"] = sum(estimee for _, estimee in kcal)

    # Le plus gros mois se juge sur la course à pied seule
    par_mois = [[a for a in acts if a["date"].month == m and a["sport"] == "Course à pied"] for m in range(1, 13)]
    d["mois"] = [round(sum(a["m"] for a in l) / 1000) for l in par_mois]
    d["moisH"] = [round(sum(a["s"] for a in l) / 3600) for l in par_mois]
    d["joursActifs"] = sorted({a["date"].strftime("%m-%d") for a in acts})
    d["joursForts"] = sorted({a["date"].strftime("%m-%d") for a in acts if a["s"] >= 4500})

    sports = {}
    for a in acts:
        sports.setdefault(a["sport"], []).append(a)
    d["sports"] = []
    for sport, l in sorted(sports.items(), key=lambda kv: -len(kv[1]))[:3]:
        km = sum(a["m"] for a in l) / 1000
        heures_sport = round(sum(a["s"] for a in l) / 3600)
        detail = f"{round(km)} km" if km >= 1 else f"{heures_sport} h" if heures_sport else ""
        d["sports"].append([sport, len(l), detail])

    d["serie"] = _serie(acts)
    d["semaine"] = [sum(a["date"].weekday() == j for a in acts) for j in range(7)]
    datees = [a["date"].hour for a in acts if a["heure"]]
    d["creneau"] = d["creneauPct"] = None
    if datees:
        h = max(range(24), key=datees.count)
        d["creneau"], d["creneauPct"] = f"{h} h – {(h + 1) % 24} h", round(datees.count(h) / len(datees) * 100)

    muscu = [a for a in acts if a["sport"] == "Musculation"]
    d["muscu"] = [sum(a["date"].month == m for a in muscu) for m in range(1, 13)] if muscu else None
    secondes = sum(a["s"] for a in muscu)
    d["muscuH"], d["muscuMin"] = round(secondes / 3600), round(secondes / 60 / len(muscu)) if muscu else 0

    d["records"] = _records(acts)

    materiel = {}
    for a in acts:
        if a["materiel"] and a["sport"] == "Course à pied" and a["m"]:
            materiel[a["materiel"]] = materiel.get(a["materiel"], 0) + a["m"]
    d["chaussures"] = [[n, round(m / 1000)] for n, m in sorted(materiel.items(), key=lambda kv: -kv[1])[:3] if round(m / 1000)]

    jusque = [a for a in toutes if a["date"].year <= annee]  # nothing from after the year told
    tout = _totaux(jusque)
    d["total"] = {"km": tout["km"], "h": tout["h"], "act": tout["activites"], "depuis": min(a["date"] for a in jusque).year}

    # Streams: every activity of the year, plus older runs to know what is a personal record.
    a_lire = [a for a in toutes if a["fichier"] and a["date"].year <= annee
              and (a["date"].year == annee or a["sport"] == "Course à pied")]
    meilleurs, anciens, cardio, traces = {}, {}, [], []
    for n, a in enumerate(a_lire):
        avancement(n, len(a_lire))
        pts = lire_trace(archive, a["fichier"])
        if not pts:
            continue
        cette_annee = a["date"].year == annee
        if a["sport"] == "Course à pied":
            table = meilleurs if cette_annee else anciens
            for cle, cible in DISTANCES:
                t = meilleur_temps(pts, cible)
                if t and (cle not in table or t < table[cle][0]):
                    table[cle] = (t, a)
        if cette_annee:
            prec = None
            for t, _, hr, _, _ in pts:
                if hr and t is not None and prec is not None and 0 < t - prec <= 30 and 30 < hr < 230:
                    cardio.append((hr, t - prec))
                if t is not None:
                    prec = t
            trace = trace_masquee(pts)
            if trace:
                traces.append(trace)
    avancement(len(a_lire), len(a_lire))

    d["temps"] = [[cle, chrono(meilleurs[cle][0]), f"{jour_court(meilleurs[cle][1]['date'])} {annee} · {meilleurs[cle][1]['nom']}",
                   cle in anciens and meilleurs[cle][0] < anciens[cle][0]]
                  for cle, _ in DISTANCES if cle in meilleurs]
    d["zones"] = None
    if sum(s for _, s in cardio) >= 1800:
        cardio.sort()
        fcmax = cardio[int(len(cardio) * 0.999)][0]
        zones = [0.0] * 5
        for hr, s in cardio:
            zones[max(0, min(4, int(hr / fcmax * 10) - 5))] += s
        d["zones"] = [round(z / sum(zones) * 100) for z in zones]
    pas = max(1, len(traces) / 30)
    d["traces"] = [traces[int(i * pas)] for i in range(min(30, len(traces)))]
    d["profil"] = _profil(d, acts)
    # Not in a Strava export: the template hides the matching slides.
    d.update(fractio=None, competitions=None, seanceFetiche=None, repetition=None, muscuSemaines=None, muscles=None,
             kudos=None, topSortie=None, fans=None, partenaires=None, photos=None, chaussuresRecords=None)
    return d
