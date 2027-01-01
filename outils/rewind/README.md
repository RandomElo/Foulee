# Rewind

Génère le « wrapped » d'une année à partir de l'export Strava que la personne t'envoie. Tout reste sur le PC, aucun appel réseau, Python 3 seul.

Ouvrir l'outil : « Foulée Rewind » dans le lanceur (une instance restée ouverte avec une ancienne version est remplacée). La page donne le mode d'emploi et un bouton « Copier le message » à envoyer à la personne, qui demande son export sur strava.com et te renvoie le .zip. Son `activities.csv` seul marche aussi (sans les diapos tirées des traces GPS : meilleurs temps, zones, tracés).

L'année par défaut est l'année en cours, et la précédente en janvier. Une donnée absente ou masquée (heure à 00:00, dénivelé) masque sa diapo ou sa ligne. Les calories absentes sont estimées (course : 1 kcal par kg et par km ; sinon MET x poids x durée), avec le poids de l'export ou 70 kg.

```bash
python3 outils/rewind/rewind.py serveur --ouvrir          # page locale, ou « Foulée Rewind » dans le lanceur
python3 outils/rewind/rewind.py export.zip --annee 2026   # même chose en ligne de commande
python3 -m unittest discover -s outils/rewind
```

Les résumés vont dans `~/.local/share/foulee-rewind/` (un fichier HTML autonome). L'archive envoyée à la page est supprimée à l'arrêt de l'outil, et un résumé enregistré se supprime depuis la page.

Non disponible dans l'export, donc diapos masquées : kudos reçus, sortie la plus applaudie, fans, partenaires, muscles travaillés, détail des fractionnés. Les traces masquent les 300 premiers et derniers mètres, et tout passage à moins de 300 m du départ ou de l'arrivée. Une trace avec un saut GPS n'est pas dessinée.

`source_strava.py` produit un dictionnaire, `rendu.py` l'injecte dans `gabarit.html`. Une autre source n'a qu'à produire le même dictionnaire.
