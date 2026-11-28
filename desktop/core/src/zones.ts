// Zones cardiaques et allure en endurance : portage de Zones (UserRefs.kt), même calcul.
import { categoryOf } from "./categories";
import { addDays } from "./dates";
import { roundToInt } from "./format";
import type { HrRefs } from "./insights";
import { isRun, type ActivityRow } from "./model";

export interface HrZone { number: number; name: string; from: number; to: number }

const NOMS = ["Récupération", "Endurance (EF)", "Tempo", "Seuil", "VMA"];

/** Zones par réserve cardiaque (Karvonen) : 50-60, 60-70, 70-80, 80-90 et 90-100 % de l'écart entre la FC de repos et la FC max. */
export function hrZonesOf(refs: HrRefs): HrZone[] {
  const reserve = Math.max(refs.max - refs.rest, 1);
  return NOMS.map((name, i) => ({ number: i + 1, name, from: roundToInt(refs.rest + reserve * (0.5 + 0.1 * i)), to: roundToInt(refs.rest + reserve * (0.6 + 0.1 * i)) }));
}

/** Allure des footings réellement courus en zone 2 sur 60 jours : vitesse (m/s) et FC pondérées par la durée, nombre de sorties. */
export function efPace(activities: ActivityRow[], refs: HrRefs, today: string): { speed: number; hr: number; runs: number } | null {
  const zone = hrZonesOf(refs)[1] as HrZone;
  const since = addDays(today, -60);
  const runs = activities.filter((a) => a.id > 0 && isRun(a) && categoryOf(a) === "easy" && a.startLocal.slice(0, 10) >= since && (a.duration ?? 0) >= 1200 &&
    (a.averageSpeed ?? 0) > 0 && (a.averageHr ?? 0) >= zone.from - 2 && (a.averageHr ?? 0) <= zone.to + 2);
  if (runs.length === 0) return null;
  const seconds = runs.reduce((s, a) => s + (a.duration as number), 0);
  const weighted = (pick: (a: ActivityRow) => number) => runs.reduce((s, a) => s + pick(a) * (a.duration as number), 0) / seconds;
  return { speed: weighted((a) => a.averageSpeed as number), hr: weighted((a) => a.averageHr as number), runs: runs.length };
}
