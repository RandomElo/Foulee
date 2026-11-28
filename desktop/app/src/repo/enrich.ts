import { analyze, parseStravaTitle, resolveTitle, type Lap, type RoleOverrides } from "@foulee/core";
import type { Seance } from "./types";

type Base = Omit<Seance, "laps" | "overrides" | "intervalTitle" | "titreDeStrava">;
/** Ce qu'Eloi a écrit sur la même sortie. */
export interface TexteStrava { nom: string; description: string; labels: string[] }

/** Ajoute les tours, les corrections de l'utilisateur et le titre de fractionné (calculé, jamais stocké). */
export function toSeance(base: Base, laps: Lap[], overrides?: RoleOverrides, strava?: TexteStrava | null): Seance {
  const o = overrides ?? laps.map(() => null);
  const course = base.type.includes("running");
  const tours = course && laps.length > 0 ? analyze(laps, new Map(), o) : null;
  // Des rôles corrigés à la main gagnent : le titre Strava ne change plus rien.
  const lu = course && strava && !o.some((x) => x !== null) ? parseStravaTitle(strava.nom, strava.description, strava.labels) : null;
  // Les côtes demandent la courbe d'altitude, que le PC ne lit pas encore.
  const title = resolveTitle(tours, null, lu);
  return { ...base, intervalTitle: title, titreDeStrava: tours === null && title !== null, laps, overrides: o };
}

export function applyOverride(current: RoleOverrides | undefined, laps: number, idx: number, role: import("@foulee/core").LapRole | null): RoleOverrides {
  const o = current ? [...current] : new Array(laps).fill(null);
  o[idx] = role;
  return o;
}
