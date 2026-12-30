import { invoke } from "@tauri-apps/api/core";
import type { DailyRow, Lap, LapRole, RoleOverrides } from "@foulee/core";
import { toSeance } from "./enrich";
import { stravaDe } from "../lib/appariementStrava";
import { localToday } from "../lib/format";
import type { Donnees, Feeling, NolioEvt, Repo, Seance, StravaAct } from "./types";

type Ligne = Record<string, unknown>;
const num = (v: unknown): number | null => (typeof v === "number" ? v : null);
const txt = (v: unknown): string | null => (typeof v === "string" ? v : null);
/** « z1,z2,z3,z4,z5 » (secondes dans chaque zone de FC) en tableau ; null si ce n'est pas cinq nombres. */
export function zones(v: unknown): number[] | null {
  if (typeof v !== "string") return null;
  const z = v.split(",").map(Number);
  return z.length === 5 && z.every((x) => Number.isFinite(x) && x >= 0) ? z : null;
}

const lap = (r: Ligne): Lap => ({
  distance: num(r.distance), duration: num(r.duration), averageSpeed: num(r.avg_speed), averageHr: num(r.avg_hr), maxHr: num(r.max_hr),
  elevationGain: num(r.elevation_gain), intensityType: txt(r.intensity_type), stepIndex: num(r.step_index),
});

export const tauriRepo: Repo = {
  async load(): Promise<Donnees> {
    const { activities: acts, laps, roles, daily, feelings: feel, nolio, strava } = await invoke<Record<"activities" | "laps" | "roles" | "daily" | "feelings" | "nolio" | "strava", Ligne[]>>("depot_charger");
    const lapsDe = new Map<number, Lap[]>();
    for (const r of laps) {
      const id = r.activity_id as number;
      const l = lapsDe.get(id);
      if (l) l.push(lap(r));
      else lapsDe.set(id, [lap(r)]);
    }
    const rolesDe = new Map<number, RoleOverrides>();
    for (const r of roles) {
      const id = r.activity_id as number;
      const o = rolesDe.get(id) ?? (lapsDe.get(id) ?? []).map(() => null);
      o[r.idx as number] = r.role as LapRole;
      rolesDe.set(id, o);
    }
    const sorties = strava.map((x): StravaAct => ({
      id: String(x.id), sport: String(x.sport), nom: String(x.nom ?? ""), description: String(x.description ?? ""),
      labels: String(x.labels ?? "").split(",").filter(Boolean), debutLocal: String(x.debut_local), dureeTotaleS: num(x.duree_totale_s) ?? 0,
    }));
    const seances = acts.map((a): Seance => {
      const base = {
        id: a.id as number, source: String(a.source), startLocal: String(a.start_local), type: String(a.type), distance: num(a.distance), duration: num(a.duration),
        averageSpeed: num(a.avg_speed), averageHr: num(a.avg_hr), maxHr: num(a.max_hr), trainingLoad: num(a.training_load), name: String(a.name ?? ""), elevation: num(a.elevation),
        manualCategory: txt(a.manual_category), trimp: num(a.trimp),
        minTemperature: num(a.min_temperature), aerobicTe: num(a.aerobic_te), hrZones: zones(a.hr_zones),
      };
      const sur = stravaDe(sorties, base as Seance);
      return toSeance({ ...base, stravaLabels: sur?.labels ?? null }, lapsDe.get(base.id) ?? [], rolesDe.get(base.id), sur);
    });
    return {
      seances,
      daily: daily.map((d): DailyRow => ({
        date: String(d.date), restingHr: num(d.resting_hr), avgStress: num(d.avg_stress), bodyBatteryHigh: num(d.body_battery_high),
        sleepSeconds: num(d.sleep_seconds), sleepScore: num(d.sleep_score), hrvNight: num(d.hrv_night), steps: num(d.steps),
      })),
      nolio: nolio.map((n): NolioEvt => ({
        id: String(n.id), genre: n.genre as NolioEvt["genre"], competition: n.competition === 1, date: String(n.date), heure: txt(n.heure), titre: String(n.titre ?? ""),
        sport: txt(n.sport), dureeS: num(n.duree_s), distanceM: num(n.distance_m), denivM: num(n.deniv_m), allureSKm: num(n.allure_s_km), allurePlafond: n.allure_plafond === 1,
        rpePrevu: num(n.rpe_prevu), ressenti: num(n.ressenti), rpePercu: num(n.rpe_percu), commentaire: txt(n.commentaire),
      })),
      strava: sorties,
      feelings: feel.map((f): Feeling => ({ activityId: f.activity_id as number, rpe: num(f.rpe), legs: num(f.legs), pain: num(f.pain), note: txt(f.note) ?? "", answeredAt: String(f.answered_at) })),
    };
  },

  setRole: (activityId, idx, role) => invoke<void>("depot_role_definir", { activityId, idx, role }),
  setCategory: (activityId, category) => invoke<void>("depot_categorie_definir", { activityId, categorie: category }),
  clearRoles: (activityId) => invoke<void>("depot_roles_effacer", { activityId }),
  saveFeeling: (f) => invoke<void>("depot_ressenti_enregistrer", { ressenti: f }),
  getSetting: (key) => invoke<string | null>("depot_reglage_lire", { cle: key }),
  setSetting: (key, value) => invoke<void>("depot_reglage_ecrire", { cle: key, valeur: value }),
  rouvrir: () => invoke<void>("db_rouvrir"),
  resetAll: () => invoke<void>("depot_tout_effacer"),
  async loadDemo() {
    // Les données de démonstration n'existent que dans les builds de développement (le bloc disparaît du build final).
    if (!import.meta.env.DEV) return 0;
    const { buildDemo } = await import("./demo");
    const { activities, daily, feelings } = await buildDemo(localToday());
    // Les valeurs suivent l'ordre des colonnes des requêtes DEMO_* de depot.rs.
    const seances = activities.map((a) => [a.id, "demo", String(a.id), a.startLocal, a.type, a.distance, a.duration, a.averageSpeed, a.averageHr, a.maxHr, a.trainingLoad, a.name, a.elevation, a.manualCategory, a.trimp]);
    const tours = activities.flatMap((a) => a.laps.map((l, idx) => [a.id, idx, l.distance, l.duration, l.averageSpeed, l.averageHr, l.maxHr, l.elevationGain, l.intensityType, l.stepIndex]));
    const jours = daily.map((d) => [d.date, d.restingHr, d.avgStress, d.bodyBatteryHigh, d.sleepSeconds, d.sleepScore, d.hrvNight, d.steps]);
    const ressentis = feelings.map((f) => [f.activityId, f.rpe, f.legs, f.pain, f.note, f.answeredAt]);
    await invoke<void>("depot_demo_charger", { demo: { seances, tours, jours, ressentis } });
    return activities.length;
  },
};
