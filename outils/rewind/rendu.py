"""Turns the data dictionary into the standalone HTML recap. Knows nothing about the source."""
import base64
import hashlib
import json
import pathlib
import re

GABARIT = pathlib.Path(__file__).with_name("gabarit.html")


def rendre(donnees):
    html = GABARIT.read_text(encoding="utf-8")
    # Only `<` can close the script element; \u003c is still plain JSON.
    texte = json.dumps(donnees, ensure_ascii=False, allow_nan=False).replace("<", "\\u003c")
    script = re.search(r"<script>(.*?)</script>", html, re.S).group(1)
    empreinte = base64.b64encode(hashlib.sha256(script.encode()).digest()).decode()
    html = html.replace("__CSP_SCRIPT__", f"'sha256-{empreinte}'")
    return html.replace("__DONNEES__", texte)
