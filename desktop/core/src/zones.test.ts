import { describe, expect, it } from "vitest";
import { efPace, hrZonesOf, type ActivityRow } from "./index";

const sortie = (id: number, date: string, patch: Partial<ActivityRow> = {}): ActivityRow => ({
  id, startLocal: `${date} 08:00:00`, type: "running", distance: 10000, duration: 3000, averageSpeed: 3.3, averageHr: 145, maxHr: 165,
  trainingLoad: null, name: "", elevation: null, intervalTitle: null, manualCategory: "easy", trimp: null, stravaLabels: null, ...patch,
});

describe("zones cardiaques", () => {
  it("donne les bornes du téléphone (Zones.of) : repos 49, max 197", () => {
    expect(hrZonesOf({ rest: 49, max: 197 }).map((z) => [z.from, z.to])).toEqual([[123, 138], [138, 153], [153, 167], [167, 182], [182, 197]]);
    expect(hrZonesOf({ rest: 49, max: 197 }).map((z) => z.name)).toEqual(["Récupération", "Endurance (EF)", "Tempo", "Seuil", "VMA"]);
  });
  it("une réserve nulle ou négative ne casse rien", () => {
    expect(hrZonesOf({ rest: 60, max: 60 })).toHaveLength(5);
  });
  it("allure EF : footings de zone 2, de 20 min au moins, sur 60 jours, pondérés par la durée", () => {
    const refs = { rest: 49, max: 197 };
    const runs = [
      sortie(1, "2026-11-10", { duration: 3000, averageSpeed: 3, averageHr: 140 }),
      sortie(2, "2026-11-12", { duration: 1500, averageSpeed: 3.6, averageHr: 155 }),
      sortie(3, "2026-11-12", { averageHr: 170 }),
      sortie(4, "2026-11-12", { duration: 1000 }),
      sortie(5, "2026-08-01"),
      sortie(6, "2026-11-12", { manualCategory: "interval" }),
      sortie(-7, "2026-11-12"),
    ];
    const ef = efPace(runs, refs, "2026-11-14")!;
    expect(ef.runs).toBe(2);
    expect(ef.speed).toBeCloseTo(3.2);
    expect(ef.hr).toBeCloseTo(145);
    expect(efPace([], refs, "2026-11-14")).toBeNull();
  });
});
