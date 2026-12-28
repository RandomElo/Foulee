import { describe, expect, it } from "vitest";
import { GlobalLoadModel } from "./globalload";
import type { ActivityRow } from "./model";

const jour = (n: number) => new Date(Date.UTC(2026, 9, 1) + n * 86_400_000).toISOString().slice(0, 10);
const course = (n: number, km: number): ActivityRow => ({
  id: n + 1, startLocal: `${jour(n)} 18:00:00`, type: "running", distance: km * 1000, duration: km * 300, averageSpeed: 3.3, averageHr: 150, maxHr: 175,
  trainingLoad: null, name: "", elevation: null, intervalTitle: null, manualCategory: null, trimp: km * 8, stravaLabels: null,
});

/** 8 semaines à ~75 km avec un repos le samedi, puis une semaine plus chargée, puis trois jours sans courir. */
function modele() {
  const acts: ActivityRow[] = [];
  for (let n = 0; n < 56; n++) if (n % 7 !== 5) acts.push(course(n, 12.5));
  for (let n = 56; n < 63; n++) if (n % 7 !== 5) acts.push(course(n, 14));
  return new GlobalLoadModel(acts, [], { rest: 50, max: 190 }, jour(65));
}

describe("charge globale : jour de repos", () => {
  it("un repos isolé après une séance garde la valeur de la veille", () => {
    const m = modele();
    // jour 61 : samedi sans course, après la course du vendredi
    expect(m.on(jour(61))?.note).toBe(m.on(jour(60))?.note);
    expect(m.on(jour(61))?.ratio).toBe(m.on(jour(60))?.ratio);
  });
  it("dès le deuxième jour de repos, la baisse se voit", () => {
    const m = modele();
    const veille = m.on(jour(63))!.note;
    expect(m.on(jour(63))?.note).toBe(m.on(jour(62))?.note);
    expect(m.on(jour(64))!.note).toBeLessThan(veille);
    expect(m.on(jour(65))!.note).toBeLessThan(m.on(jour(64))!.note);
  });
  it("un jour de course ne change pas", () => {
    const m = modele();
    expect(m.on(jour(62))!.note).toBeGreaterThan(0);
    expect(m.after(course(62, 14))?.note).toBe(m.on(jour(62))?.note);
  });
});
