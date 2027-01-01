#!/usr/bin/env python3
"""Wrapped of another person from their Strava export.

    python3 rewind.py serveur                      local page (127.0.0.1)
    python3 rewind.py export.zip|activities.csv [--annee 2026]    same thing from the terminal
"""
import argparse
import os
import pathlib
import re
import sys
import unicodedata

sys.dont_write_bytecode = True

import rendu
import source_strava


def dossier_sorties():
    base = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
    return pathlib.Path(base) / "foulee-rewind"


def nom_fichier(donnees):
    s = unicodedata.normalize("NFD", donnees["nom"]).encode("ascii", "ignore").decode().lower()
    return f"{re.sub(r'[^a-z0-9]+', '-', s).strip('-') or 'rewind'}-{donnees['an']}.html"


def libre(chemin):
    """Never overwrite someone else's recap with the same first name and year."""
    n, essai = 1, chemin
    while essai.exists():
        n += 1
        essai = chemin.with_stem(f"{chemin.stem}-{n}")
    return essai


def ecrire(chemin, html):
    """Private file: it holds someone else's data."""
    chemin.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    fd = os.open(chemin, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        f.write(html)
    return chemin


def main(argv=None):
    p = argparse.ArgumentParser(description="Wrapped à partir d'un export Strava (.zip ou activities.csv), sans réseau.")
    p.add_argument("archive", help="export .zip ou activities.csv, ou « serveur » pour la page locale")
    p.add_argument("--annee", type=int, help="par défaut l'année en cours, ou la précédente en janvier")
    p.add_argument("--nom", default="", help="prénom affiché (sinon celui de l'export)")
    p.add_argument("--fuseau", default="Europe/Paris")
    p.add_argument("--sortie", type=pathlib.Path, help="fichier HTML à écrire")
    p.add_argument("--port", type=int, default=8137)
    p.add_argument("--ouvrir", action="store_true", help="avec « serveur » : ouvre le navigateur")
    a = p.parse_args(argv)
    if a.archive == "serveur":
        import serveur
        serveur.lancer(a.port, a.ouvrir)
        return 0
    try:
        annee = a.annee or source_strava.apercu(a.archive, a.fuseau)["defaut"]
        donnees = source_strava.construire(a.archive, annee, a.nom, a.fuseau,
                                           lambda n, t: print(f"\r{n}/{t} fichiers GPS", end="", file=sys.stderr))
    except (source_strava.ArchiveInvalide, KeyError) as e:
        print(f"Erreur : {e}", file=sys.stderr)
        return 1
    print(file=sys.stderr)
    print(ecrire(a.sortie or libre(dossier_sorties() / nom_fichier(donnees)), rendu.rendre(donnees)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
