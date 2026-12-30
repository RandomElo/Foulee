// Appariement Strava : mêmes cas que StravaMatchTest (Kotlin).
import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import type { Seance, StravaAct } from "../repo/types";
import { stravaDe } from "./appariementStrava";

type Cas = { name: string; seance: [string, number]; strava: [string, string, number][]; match?: string | null; ts?: string | null };
const f = JSON.parse(readFileSync(new URL("../../../../shared/fixtures/strava-match.json", import.meta.url), "utf8")) as { commun: Cas[]; divergences: Cas[] };
const trouve = (c: Cas) => {
  const s = { startLocal: c.seance[0], duration: c.seance[1] } as Seance;
  const sorties = c.strava.map(([id, debutLocal, dureeTotaleS]) => ({ id, debutLocal, dureeTotaleS }) as StravaAct);
  return stravaDe(sorties, s)?.id ?? null;
};

describe("appariement Strava", () => {
  it("une sortie pour deux séances proches : le PC la donne aux deux (le téléphone ne devine rien)", () => {
    const sorties = [{ id: "1", debutLocal: "2026-11-10T07:00:00", dureeTotaleS: 3000 } as StravaAct];
    for (const startLocal of ["2026-11-10 07:00:10", "2026-11-10 06:59:50"]) expect(stravaDe(sorties, { startLocal, duration: 3000 } as Seance)?.id).toBe("1");
  });
  it.each(f.commun)("$name", (c) => expect(trouve(c)).toBe(c.match));
  it.each(f.divergences)("règle du PC, plus stricte que le téléphone : $name", (c) => expect(trouve(c)).toBe(c.ts));
});
