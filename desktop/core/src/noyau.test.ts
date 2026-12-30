// Caractérisation de loadcompare, insights, refs et categories : on fige le comportement actuel.
import { describe, expect, it } from "vitest";
import { categoryLabel, categoryOf, CATEGORIES, detectedCategory, sportLabel } from "./categories";
import { addDays } from "./dates";
import { adviceOf, analyzeLoad, hrRefs, round1, trimp, zoneOf } from "./insights";
import { compareLoad, pluralLabel } from "./loadcompare";
import { dayOf, isRun, type ActivityRow, type DailyRow } from "./model";
import { racePaces } from "./refs";

const act = (o: Partial<ActivityRow> = {}): ActivityRow => ({
  id: 1, startLocal: "2026-11-10 07:00:00", type: "running", distance: 10000, duration: 3000, averageSpeed: 3.3, averageHr: 150, maxHr: 180, trainingLoad: null,
  name: "Sortie", elevation: 0, intervalTitle: null, manualCategory: null, trimp: null, stravaLabels: null, ...o,
});
const jour = (date: string, o: Partial<DailyRow> = {}): DailyRow => ({ date, restingHr: 48, avgStress: 30, bodyBatteryHigh: 80, sleepSeconds: 27000, sleepScore: 80, hrvNight: 60, steps: 9000, ...o });
const AUJ = "2026-11-10";

describe("catégories", () => {
  it("la priorité : manuel, sports, Race, fractionné, LongRun, distance", () => {
    expect(detectedCategory(act({ type: "hiit" }))).toBe("strength");
    expect(detectedCategory(act({ type: "cycling", stravaLabels: ["Race"] }))).toBe("other");
    expect(detectedCategory(act({ stravaLabels: ["RACE"], intervalTitle: "x" }))).toBe("competition");
    expect(detectedCategory(act({ intervalTitle: "x", stravaLabels: ["LongRun"] }))).toBe("interval");
    expect(detectedCategory(act({ stravaLabels: ["longrun"], distance: 5000 }))).toBe("long");
    expect(detectedCategory(act({ distance: 19000 }))).toBe("long");
    expect(detectedCategory(act({ distance: 18999 }))).toBe("easy");
    expect(detectedCategory(act({ distance: null }))).toBe("easy");
    expect(categoryOf(act({ manualCategory: "other" }))).toBe("other");
    expect(categoryOf(act({ manualCategory: "n'importe quoi" }))).toBe("easy");
  });
  it("libellés et sports", () => {
    expect(CATEGORIES.map(categoryLabel)).toEqual(["Compétition", "Fractionné", "Sortie longue", "Footing", "Musculation", "Autre sport"]);
    expect(CATEGORIES.map(pluralLabel)).toEqual(["Compétitions", "Fractionnés", "Sorties longues", "Footings", "Musculation", "Autres sports"]);
    expect([sportLabel("cycling"), sportLabel("lap_swimming"), sportLabel("toString"), sportLabel("inconnu")]).toEqual(["Vélo", "Natation", null, null]);
    expect([isRun(act({ type: "trail_running" })), isRun(act({ type: "walking" }))]).toEqual([true, false]);
    expect(dayOf(act())).toBe(AUJ);
  });
});

describe("références et allures de course", () => {
  it("marathon tiré du semi, records inconnus ignorés", () => {
    expect(racePaces({ vma: 0, rec5: 0, rec10: 0, recHalf: 0 })).toEqual([]);
    const r = racePaces({ vma: 19.2, rec5: 1008, rec10: 2222, recHalf: 5028 });
    expect(r.map(([n]) => n)).toEqual(["5 km", "10 km", "semi", "marathon"]);
    expect(r[0]![1]).toBeCloseTo(201.6, 10);
    expect(r[2]![1]).toBeCloseTo(238.3221, 3);
    expect(r[3]![1]).toBeCloseTo((5028 * 2 ** 1.06) / 42.195, 10);
  });
});

describe("repères et charge", () => {
  it("FC de repos : moyenne des 30 jours, FC max : réglage puis données puis défauts", () => {
    expect(hrRefs([], [], AUJ, { hrMax: 0, hrRest: 0 })).toEqual({ rest: 50, max: 190 });
    const daily = [jour(addDays(AUJ, -31), { restingHr: 90 }), jour(addDays(AUJ, -30), { restingHr: 44 }), jour(AUJ, { restingHr: 47 })];
    expect(hrRefs([act()], daily, AUJ, { hrMax: 0, hrRest: 0 })).toEqual({ rest: 46, max: 180 });
    expect(hrRefs([act()], daily, AUJ, { hrMax: 195, hrRest: 42 })).toEqual({ rest: 42, max: 195 });
  });
  it("TRIMP : la courbe gagne, sinon la FC moyenne, sinon rien", () => {
    const refs = { rest: 50, max: 190 };
    expect(trimp(act({ trimp: 42 }), refs)).toBe(42);
    expect(trimp(act({ averageHr: null }), refs)).toBeNull();
    expect(trimp(act({ duration: 0 }), refs)).toBeNull();
    const x = 100 / 140;
    expect(trimp(act(), refs)).toBeCloseTo(50 * x * 0.64 * Math.exp(1.92 * x), 10);
    expect(trimp(act({ averageHr: 30 }), refs)).toBe(0);
  });
  it("zones de fatigue, conseils et arrondi", () => {
    expect([0, 2.9, 3, 6.9, 7, 8.4, 8.5].map(zoneOf)).toEqual(["fresh", "fresh", "optimal", "optimal", "high", "high", "overload"]);
    expect(adviceOf("fresh")).toContain("Bien reposé");
    expect(adviceOf("overload")).toContain("Surcharge");
    expect(adviceOf(null)).toContain("Pas assez d'entraînement");
    expect([round1(1.25), round1(1.04)]).toEqual([1.3, 1]);
  });
  it("base vide : pas de forme, pas de courbe", () => {
    const a = analyzeLoad([], [], AUJ);
    expect([a.load, a.readiness, a.previousWeek, a.weekRef]).toEqual([[], null, null, 1]);
  });
  it("sommeil court pénalisé même sans historique, fatigue inconnue au début", () => {
    const a = analyzeLoad([], [jour(AUJ, { sleepSeconds: 5 * 3600 })], AUJ);
    const f = a.readiness!.factors.find((x) => x.key === "sleep")!;
    expect([f.z, f.status, f.note]).toEqual([-1.2, "low", "pas encore assez d'historique"]);
  });
  it("sans sommeil ni VFC, pas de note de forme", () => {
    expect(analyzeLoad([], [jour(AUJ, { sleepSeconds: null, hrvNight: null })], AUJ).readiness).toBeNull();
  });
});

describe("comparaison avec les semaines d'avant", () => {
  const points = (m: Record<number, number>) => ({ pointsOf: (a: ActivityRow) => m[a.id] ?? null });
  const seance = (id: number, k: number, o: Partial<ActivityRow> = {}) => act({ id, startLocal: `${addDays(AUJ, -k)} 07:00:00`, ...o });

  it("fenêtres : aujourd'hui à J-6 contre trois blocs de 7 jours, J-28 exclu", () => {
    const acts = [seance(1, 0), seance(2, 6), seance(3, 7), seance(4, 27), seance(5, 28)];
    const c = compareLoad(acts, points({ 1: 2, 2: 2, 3: 3, 4: 3, 5: 99 }), AUJ);
    expect([c.current.from, c.current.to, c.current.points]).toEqual(["2026-11-04", AUJ, 4]);
    expect(c.previous.map((w) => w.points)).toEqual([3, 0, 3]);
    expect([c.avgPoints, c.delta, c.avgKm]).toEqual([2, 2, 7]);
  });
  it("charge stable sous 0,8 point", () => {
    expect(compareLoad([], points({}), AUJ).explanation).toBe("Charge stable : 0 cette semaine glissante, contre 0 en moyenne les trois semaines d'avant.");
  });
  it("hausse expliquée par le type de séance, avec la contrepartie", () => {
    const acts = [seance(1, 1, { intervalTitle: "x" }), seance(2, 2, { intervalTitle: "y" }), seance(3, 8), seance(4, 15), seance(5, 22)];
    const c = compareLoad(acts, points({ 1: 4, 2: 4, 3: 2, 4: 2, 5: 2 }), AUJ);
    expect(c.explanation).toBe("Charge en hausse de 6 points, surtout parce que tu as fait plus de fractionné (2 contre 0 par semaine avant), même si tu as fait moins de footings (0 contre 1).");
    expect(c.categories.map((x) => x.category)).toEqual(["interval", "easy"]);
  });
  it("baisse sans type qui ressorte", () => {
    const acts = [seance(1, 8), seance(2, 15, { type: "cycling" }), seance(3, 22, { type: "strength_training" })];
    const c = compareLoad(acts, points({ 1: 1, 2: 1, 3: 1 }), AUJ);
    expect(c.explanation).toBe("Charge en baisse de 1 point, sans type de séance qui ressorte : c'est l'ensemble qui est moins chargé.");
  });
});
