import type { ActivityRow } from "@foulee/core";
import type { Seance, StravaAct } from "../repo/types";

const TOLERANCE_DEBUT_S = 120;
const TOLERANCE_DUREE = 0.03;

const secondes = (local: string) => Date.parse(`${local.slice(0, 19)}Z`) / 1000;

/** L'activité Strava d'une séance de la montre : départ à 2 minutes près et durée à 3 % près (comme l'ancien serveur Strava). La plus proche si plusieurs. */
export function stravaDe(strava: StravaAct[], s: Seance): StravaAct | null {
  if (s.duration === null || s.duration <= 0) return null;
  const debut = secondes(s.startLocal);
  const candidats = strava
    .filter((a) => Math.abs(secondes(a.debutLocal) - debut) <= TOLERANCE_DEBUT_S && Math.abs(a.dureeTotaleS - s.duration!) <= s.duration! * TOLERANCE_DUREE)
    .sort((a, b) => Math.abs(secondes(a.debutLocal) - debut) - Math.abs(secondes(b.debutLocal) - debut));
  return candidats[0] ?? null;
}

/** Le sport de Strava en type Garmin, pour que la liste et les couleurs le traitent comme les autres activités (comme StravaSync.garminType d'Android). */
export function typeGarmin(sport: string): string {
  switch (sport) {
    case "Run": case "VirtualRun": return "running";
    case "TrailRun": return "trail_running";
    case "WeightTraining": case "Crossfit": return "strength_training";
    case "Ride": case "VirtualRide": case "EBikeRide": case "GravelRide": case "MountainBikeRide": return "cycling";
    case "Swim": return "lap_swimming";
    case "Walk": return "walking";
    case "Hike": return "hiking";
    default: return "other";
  }
}

/** Une sortie que seul Strava connaît (musculation, course sans la montre) : une ligne de la liste, sans fiche ni charge. */
export interface SortieStrava extends ActivityRow {
  seulementStrava: true;
}

/** Les sorties Strava qu'aucune séance de la montre ne couvre. Id négatif (moins l'id Strava) : jamais confondu avec une séance. */
export function sortiesSeulementStrava(strava: StravaAct[], seances: Seance[]): SortieStrava[] {
  const prises = new Set(seances.map((s) => stravaDe(strava, s)?.id).filter((id): id is string => id !== undefined));
  return strava.filter((a) => !prises.has(a.id) && Number(a.id) > 0).map((a) => ({
    seulementStrava: true, id: -Number(a.id), startLocal: a.debutLocal.replace("T", " "), type: typeGarmin(a.sport), distance: null, duration: a.dureeTotaleS,
    averageSpeed: null, averageHr: null, maxHr: null, trainingLoad: null, name: a.nom, elevation: null, intervalTitle: null, manualCategory: null, trimp: null,
    stravaLabels: a.labels,
  }));
}

const NOMS: Record<string, string> = { Race: "Compétition", Workout: "Entraînement", LongRun: "Sortie longue" };

/** Les labels de Strava dans les mots de l'appli. */
export const libelleLabel = (l: string): string => NOMS[l] ?? l;
