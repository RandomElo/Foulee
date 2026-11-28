import { describe, expect, it } from "vitest";
import { addDays, analyzeLoad, donneesMontre, formatPoint, healthSummary, hours, indexDeDate, joursParZone, progression, shortDuration, type ActivityRow, type DailyRow } from "./index";

const AUJOURDHUI = "2026-11-14";
const jours = Array.from({ length: 90 }, (_, i) => addDays(AUJOURDHUI, i - 89));
const daily = (sommeilH: number, vfc: number): DailyRow[] =>
  jours.map((date, i) => ({ date, restingHr: 48 + (i % 3), avgStress: 30, bodyBatteryHigh: 80, sleepSeconds: sommeilH * 3600, sleepScore: 80, hrvNight: vfc + (i % 5), steps: 9000 }));
const run = (id: number, date: string): ActivityRow => ({
  id, startLocal: `${date} 08:00:00`, type: "running", distance: 10000, duration: 3000, averageSpeed: 3.3, averageHr: 145, maxHr: 165,
  trainingLoad: null, name: "", elevation: null, intervalTitle: null, manualCategory: null, trimp: null, stravaLabels: null,
});
const footings = jours.filter((_, i) => i % 2 === 0).map((d, i) => run(i + 1, d));

describe("indicateurs de santé", () => {
  it("donne les cinq indicateurs avec assez de données", () => {
    const d = daily(7.8, 60);
    const m = healthSummary(30, footings, d, analyzeLoad(footings, d, AUJOURDHUI), AUJOURDHUI);
    expect(m.map((x) => x.key)).toEqual(["recovery", "sleep", "hrv", "fitness", "fatigue"]);
    const sommeil = m.find((x) => x.key === "sleep")!;
    expect(sommeil.status).toBe("good");
    expect(sommeil.value).toBe("7 h 48");
    expect(sommeil.delta).toBe("comme d'habitude");
    expect(sommeil.series).toHaveLength(30);
    const vfc = m.find((x) => x.key === "hrv")!;
    expect(vfc.band).toBeDefined();
    expect(vfc.status).toBe("normal");
    expect(m.find((x) => x.key === "fitness")!.unit).toBe("/km à 150 bpm");
  });
  it("un sommeil court est « Insuffisant » et une VFC effondrée est sous la norme", () => {
    const d = daily(7.8, 60).map((x, i) => (i >= 83 ? { ...x, sleepSeconds: 5.5 * 3600, hrvNight: 35 } : x));
    const m = healthSummary(30, footings, d, analyzeLoad(footings, d, AUJOURDHUI), AUJOURDHUI);
    expect(m.find((x) => x.key === "sleep")!.statusLabel).toBe("Insuffisant");
    expect(m.find((x) => x.key === "hrv")!.status).toBe("low");
  });
  it("sans données, aucun indicateur ne s'invente", () => {
    expect(healthSummary(30, [], [], analyzeLoad([], [], AUJOURDHUI), AUJOURDHUI)).toEqual([]);
  });
  it("formats d'heures", () => {
    expect(hours(7 * 3600 + 5 * 60)).toBe("7 h 05");
    expect(shortDuration(-45 * 60)).toBe("45 min");
    expect(shortDuration(70 * 60)).toBe("1 h 10");
  });
});

describe("courbes de la page Forme", () => {
  it("un point se lit dans l'unité de son indicateur, comme sur le téléphone", () => {
    expect(formatPoint("recovery", 72)).toBe("72/100");
    expect(formatPoint("sleep", 7.1)).toBe("7\u00a0h\u00a006");
    expect(formatPoint("hrv", 54)).toBe("54\u00a0ms");
    expect(formatPoint("fitness", 275.4)).toBe("4:35/km");
    expect(formatPoint("fatigue", 5.5)).toBe("5,5/10");
  });
  it("retrouve une date dans une série par jour ou par semaine", () => {
    const parJour: [string, number][] = [["2026-11-12", 1], ["2026-11-13", 2]];
    expect(indexDeDate(parJour, "2026-11-13")).toBe(1);
    expect(indexDeDate(parJour, "2026-11-11")).toBe(-1);
    expect(indexDeDate(parJour, "2026-11-14")).toBe(-1);
    expect(indexDeDate(parJour, null)).toBe(-1);
    expect(indexDeDate([["2026-11-02", 1], ["2026-11-09", 2]], "2026-11-08", 7)).toBe(0);
  });
  it("« Ma progression » reprend la charge globale jour par jour et compte les jours par zone", () => {
    const d = daily(7.8, 60);
    const analyse = analyzeLoad(footings, d, AUJOURDHUI);
    const p = progression(analyse, AUJOURDHUI, 30);
    expect(p).toHaveLength(30);
    expect(p[29]!.date).toBe(AUJOURDHUI);
    expect(p[29]!.total).toBe(analyse.globalPartsOn(AUJOURDHUI)!.total);
    expect(joursParZone(p).reduce((a, b) => a + b, 0)).toBe(p.filter((x) => x.total !== null).length);
    expect(joursParZone([0, 5, 9, 13, 17, 20].map((total) => ({ date: AUJOURDHUI, total, montre: true })))).toEqual([1, 1, 1, 1, 2]);
  });
  it("données de la montre : par jour avec les trous, puis par semaine au-delà de 90 jours", () => {
    const d = daily(8, 60).filter((x) => x.date !== addDays(AUJOURDHUI, -1));
    const court = donneesMontre(d, AUJOURDHUI, 7);
    expect(court.pas).toBe(1);
    expect(court.series.sommeil).toHaveLength(7);
    expect(court.series.sommeil[5]).toEqual([addDays(AUJOURDHUI, -1), null]);
    expect(court.series.sommeil[6]![1]).toBe(8);
    const long = donneesMontre(d, AUJOURDHUI, 365);
    expect(long.pas).toBe(7);
    expect(long.series.pas.length).toBeGreaterThanOrEqual(52);
    expect(long.series.pas.length).toBeLessThanOrEqual(54);
    expect(long.series.pas.at(-1)![1]).toBe(9000);
  });
});
