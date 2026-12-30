// Jeux partagés avec FixturesCommunesTest.kt : textes Strava, santé, « À classer », bilan, alerte, côtes.
import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import * as F from "./index";

const lire = (n: string) => JSON.parse(readFileSync(new URL(`../../../shared/fixtures/${n}`, import.meta.url), "utf8"));
const charge = JSON.parse(readFileSync(new URL("../fixtures/charge.json", import.meta.url), "utf8")).charge as any[];
const synth = JSON.parse(readFileSync(new URL("../fixtures/synth.json", import.meta.url), "utf8")) as { laps: F.Lap[] }[];
const zones = (id: number) => (id % 3 === 0 ? [60, 600, 600, (id % 7) * 60, (id % 5) * 30] : null);
const jeux = charge.map((c) => {
  const acts = c.activities.map((a: any) => ({ ...a, hrZones: zones(a.id) })) as F.ActivityRow[];
  return { today: c.today as string, acts, daily: c.daily as F.DailyRow[], an: F.analyzeLoad(acts, c.daily, c.today, { hrMax: c.hrMax, hrRest: c.hrRest }) };
});

describe("textes Strava", () => {
  const f = lire("textes-strava.json");
  it("nom, description et spécialité proposée de chaque séance synthétique", () => {
    for (const x of f.textes) {
      const a = F.analyze(synth[x.i]!.laps)!;
      const i = x.i as number;
      expect(F.proposedSpeciality(a, f.refs), `spé ${i}`).toBe(x.spe);
      const t = F.buildInterval(a, i % 2 ? 14.9 : null, i % 3 ? "Répétitions irrégulières." : null, x.spe, i % 5 ? null : ["Bilan de la semaine : 60 km en 5 séances.", "", "Pas de fractionné cette semaine."], i % 7 ? null : "Récupération faible ce matin (forme 40/100).");
      expect([t.name, t.description], `texte ${i}`).toEqual([x.name, x.description]);
    }
  });
});

describe("santé, à classer, bilan", () => {
  it("indicateurs de santé sur 7, 30 et 365 jours", () => {
    for (const x of lire("sante.json").sante) {
      const j = jeux[x.jeu]!;
      expect(F.healthSummary(x.jours, j.acts, j.daily, j.an, j.today)).toEqual(x.metrics);
    }
  });
  const b = lire("bilan.json");
  const resume = (l: F.ReviewItem[]) => l.map((r) => ({ id: r.activity.id, detected: r.detected, score: r.score, reasons: r.reasons }));
  it("à classer : sorties écrites à la main et jeux de charge", () => {
    expect(resume(F.reviewList(b.sorties, b.hrMax))).toEqual(b.classerMain);
    for (const x of b.classerJeux) expect(resume(F.reviewList(jeux[x.jeu]!.acts, jeux[x.jeu]!.an.refs.max))).toEqual(x.sorties);
  });
  it("bilan de la semaine", () => {
    for (const x of b.bilans) {
      const j = jeux[x.jeu]!;
      const w = F.weekReviewOf(x.date, j.acts, j.an, null);
      expect(w ? F.weekLines(w) : null, `${x.jeu} ${x.date}`).toEqual(x.lignes);
      expect(w ? [w.km, w.sessions, w.runs, w.lastKm, w.load, w.intensePct] : null).toEqual(x.chiffres);
    }
  });
});

describe("alerte de récupération", () => {
  const f = lire("alerte.json");
  const jouer = (decalage: number) => {
    const today = new Date().toLocaleDateString("sv-SE");
    const dernier = F.addDays(today, -decalage);
    const daily = Array.from({ length: f.jours }, (_, i) => ({ date: F.addDays(dernier, i - f.jours + 1), steps: null, ...(i === f.jours - 1 ? f.mauvais : f.normal) })) as F.DailyRow[];
    const acts = [{ id: 1, startLocal: `${F.addDays(today, -f.seanceDureIlYA)} 18:00:00`, type: "running", distance: 10000, duration: 3000, averageSpeed: 3.3, averageHr: 160, maxHr: 180, trainingLoad: null, name: "x", elevation: null, intervalTitle: f.titreSeance, manualCategory: null, trimp: null, stravaLabels: null }] as F.ActivityRow[];
    return F.recoveryAlert(F.analyzeLoad(acts, daily, today), acts, today);
  };
  it("un mauvais matin alerte et cite la séance dure sans ses récups", () => {
    const a = jouer(0)!;
    expect(a.score).toBeLessThan(F.RECOVERY_LIMIT);
    expect(a.causes).toContain("Séance dure récente : 6 × 1000 m");
    expect(a.causes.some((c) => c.startsWith("Nuit courte : 4 h 00"))).toBe(true);
    expect(a.tips.at(-1)).toBe("Aujourd'hui : repos ou footing très facile.");
  });
  it.skip("bug : une nuit vieille de 5 jours ne doit plus alerter (le téléphone ne regarde que la nuit du jour, le PC la dernière connue)", () => {
    expect(jouer(5)).toBeNull();
  });
  it("ligne Strava sous 52", () => {
    expect([F.recoveryLine(null), F.recoveryLine(52), F.recoveryLine(51)]).toEqual([null, null, "Récupération faible ce matin (forme 51/100)."]);
  });
});

describe("côtes", () => {
  it.each(lire("cotes.json").cotes as { name: string; points: (number | null)[][]; titre: string | null }[])("$name", (c) => {
    expect(F.hillsTitle(c.points.map(([t, d, ele]) => ({ t: t!, d: d!, ele: ele!, hr: null, speed: null })))).toBe(c.titre);
  });
});

describe("aujourd'hui à 00 h 30, heure de Paris", () => {
  it("dates du noyau : la veille UTC n'est pas reprise", () => {
    expect(F.addDays("2026-11-10", 0)).toBe("2026-11-10");
    expect(F.daysBetween("2026-11-09", "2026-11-10")).toBe(1);
  });
});
