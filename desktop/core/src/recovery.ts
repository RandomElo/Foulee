// « Récup · 7 nuits » : la semaine de nuits face à l'habituel. Portage identique de RecoveryWeek.kt.
// Base : les 28 nuits qui précèdent les 7 dernières. L'habituel est la médiane de la base.
import { addDays, daysBetween } from "./dates";
import { dec, NBSP } from "./format";
import { hours } from "./health";
import { dayOf, isRun, type ActivityRow, type DailyRow } from "./model";

export type RecoveryState = "normal" | "watch" | "degraded" | "short";

export interface RecoveryLine { label: string; value: string; usual: string }
export interface RecoveryNight { date: string; day: string; hrv: string; restingHr: string; sleep: string; low: boolean }
export interface RecoveryWeek {
  state: RecoveryState;
  stateLabel: string;
  /** Moyenne des notes des nuits, null s'il n'y en a pas assez. */
  score: number | null;
  from: string;
  to: string;
  period: string;
  lines: RecoveryLine[];
  /** Les nuits basses : « mer. 25 (VFC 47 ms) ». */
  low: string[];
  nights: RecoveryNight[];
}

const WINDOW = 7;
const BASE = 28;
const MIN_BASE = 14;
const MIN_NIGHTS = 4;
const LOW_NIGHT = -1;
const MAD_TO_SD = 1.4826;

const LABELS: Record<RecoveryState, string> = { normal: "normale", watch: "à surveiller", degraded: "dégradée", short: "pas assez de nuits" };
// Lundi en premier. Écrits ici pour que le téléphone et le PC affichent les mêmes dates.
const DAYS = ["lun.", "mar.", "mer.", "jeu.", "ven.", "sam.", "dim."];
const MONTHS = ["janv", "févr", "mars", "avr", "mai", "juin", "juil", "août", "sept", "oct", "nov", "déc"];

const dayName = (iso: string): string => `${DAYS[((daysBetween("2024-01-01", iso) % 7) + 7) % 7]} ${Number(iso.slice(8, 10))}`;
const dayMonth = (iso: string): string => `${Number(iso.slice(8, 10))} ${MONTHS[Number(iso.slice(5, 7)) - 1]}`;
const period = (from: string, to: string): string => `Nuits du ${from.slice(0, 7) === to.slice(0, 7) ? Number(from.slice(8, 10)) : dayMonth(from)} au ${dayMonth(to)}`;

const median = (v: number[]): number => {
  const s = [...v].sort((a, b) => a - b);
  const mid = Math.floor(s.length / 2);
  return s.length % 2 === 1 ? (s[mid] as number) : ((s[mid - 1] as number) + (s[mid] as number)) / 2;
};
const mean = (v: number[]): number => v.reduce((a, b) => a + b, 0) / v.length;

interface Measure {
  label: string;
  /** Nom court, pour la raison d'une nuit basse. */
  short: string;
  of: (d: DailyRow) => number | null;
  /** Écart absolu médian minimal : en dessous, ce n'est que du bruit. */
  floor: number;
  /** -1 quand monter est mauvais (FC de repos). */
  sign: number;
  value: (v: number) => string;
  usual: (v: number) => string;
}

const MEASURES: Measure[] = [
  { label: "VFC", short: "VFC", of: (d) => d.hrvNight, floor: 3, sign: 1, value: (v) => `${dec(v)}${NBSP}ms`, usual: (v) => dec(v) },
  { label: "FC de repos", short: "FC repos", of: (d) => d.restingHr, floor: 1, sign: -1, value: (v) => `${dec(v)}${NBSP}bpm`, usual: (v) => dec(v) },
  { label: "Sommeil", short: "sommeil", of: (d) => d.sleepSeconds, floor: 20 * 60, sign: 1, value: hours, usual: hours },
];

/** Une nuit existe quand la montre a mesuré la VFC ou le sommeil : la FC de repos seule vient aussi de la journée. */
const isNight = (d: DailyRow): boolean => d.hrvNight !== null || d.sleepSeconds !== null;

/** Km et jours courus sur les 7 jours qui finissent à `end`. */
function runWeek(runs: ActivityRow[], end: string): { km: number; days: number } {
  const start = addDays(end, 1 - WINDOW);
  const inside = runs.filter((a) => dayOf(a) >= start && dayOf(a) <= end);
  return { km: inside.reduce((s, a) => s + (a.distance ?? 0), 0) / 1000, days: new Set(inside.map(dayOf)).size };
}

/** Null sans nuit reçue, ou avec moins de 14 nuits de base. */
export function recoveryWeek(activities: ActivityRow[], daily: DailyRow[], today: string): RecoveryWeek | null {
  const nights = new Map(daily.filter((d) => d.date <= today && isNight(d)).map((d) => [d.date, d]));
  if (nights.size === 0) return null;
  // La fenêtre s'arrête à la dernière nuit reçue : celle du jour n'est pas toujours synchronisée.
  const to = [...nights.keys()].reduce((a, b) => (a > b ? a : b));
  const from = addDays(to, 1 - WINDOW);
  const present = (dates: string[]) => dates.map((d) => nights.get(d)).filter((d): d is DailyRow => d !== undefined);
  const baseDates = Array.from({ length: BASE }, (_, i) => addDays(from, i - BASE));
  if (present(baseDates).length < MIN_BASE) return null;
  // Chaque mesure prend toutes ses valeurs de la base, même d'un jour sans nuit.
  const byDate = new Map(daily.map((d) => [d.date, d]));
  const base = baseDates.map((d) => byDate.get(d)).filter((d): d is DailyRow => d !== undefined);
  const refs = MEASURES.flatMap((m) => {
    const v = base.map(m.of).filter((x): x is number => x !== null);
    if (v.length < MIN_BASE) return [];
    const usual = median(v);
    return [{ m, usual, spread: MAD_TO_SD * Math.max(median(v.map((x) => Math.abs(x - usual))), m.floor) }];
  });
  if (refs.length === 0) return null;

  const dates = Array.from({ length: WINDOW }, (_, i) => addDays(from, i));
  const notes: number[] = [];
  const low: string[] = [];
  const rows: RecoveryNight[] = dates.map((date) => {
    const d = nights.get(date);
    let isLow = false;
    if (d) {
      const z = refs.flatMap((r) => {
        const x = r.m.of(d);
        return x === null ? [] : [{ m: r.m, x, z: (r.m.sign * (x - r.usual)) / r.spread }];
      });
      if (z.length > 0) {
        const note = mean(z.map((e) => e.z));
        notes.push(note);
        isLow = note <= LOW_NIGHT;
        if (isLow) {
          const worst = z.reduce((a, b) => (b.z < a.z ? b : a));
          low.push(`${dayName(date)} (${worst.m.short} ${worst.m.value(worst.x)})`);
        }
      }
    }
    const show = (m: Measure) => {
      const x = d ? m.of(d) : null;
      return x === null ? "–" : m.value(x);
    };
    return { date, day: dayName(date), hrv: show(MEASURES[0] as Measure), restingHr: show(MEASURES[1] as Measure), sleep: show(MEASURES[2] as Measure), low: isLow };
  });

  const enough = notes.length >= MIN_NIGHTS;
  const score = enough ? mean(notes) : null;
  const state: RecoveryState = score === null ? "short" : score <= -0.5 || low.length >= 3 ? "degraded" : score <= -0.25 || low.length >= 2 ? "watch" : "normal";

  const week = present(dates);
  const lines: RecoveryLine[] = MEASURES.map((m) => {
    const v = week.map(m.of).filter((x): x is number => x !== null);
    const ref = refs.find((r) => r.m === m);
    return { label: m.label, value: v.length > 0 ? m.value(mean(v)) : "–", usual: ref ? m.usual(ref.usual) : "–" };
  });
  const runs = activities.filter(isRun);
  const first = runs.length > 0 ? runs.map(dayOf).reduce((a, b) => (a < b ? a : b)) : null;
  // Les 4 semaines de la base, sans celles d'avant la première course connue.
  const before = [3, 2, 1, 0].map((k) => addDays(from, -1 - WINDOW * k)).filter((end) => first !== null && first <= addDays(end, 1 - WINDOW)).map((end) => runWeek(runs, end));
  const now = runWeek(runs, to);
  lines.push({ label: "Course", value: `${dec(now.km)}${NBSP}km`, usual: before.length > 0 ? `${dec(median(before.map((w) => w.km)))}${NBSP}km` : "–" });
  lines.push({ label: "Jours courus", value: String(now.days), usual: before.length > 0 ? dec(median(before.map((w) => w.days))) : "–" });

  return { state, stateLabel: LABELS[state], score, from, to, period: period(from, to), lines, low, nights: rows };
}
