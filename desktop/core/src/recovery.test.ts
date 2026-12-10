import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { recoveryWeek, type RecoveryWeek } from "./recovery";
import type { ActivityRow, DailyRow } from "./model";

// Cas inventés, résultats calculés par RecoveryWeek.kt (banc : run.sh export-recup).
interface Cas { name: string; today: string; activities: ActivityRow[]; daily: DailyRow[]; result: RecoveryWeek | null }
const cas = JSON.parse(readFileSync(new URL("../fixtures/recup.json", import.meta.url), "utf8")) as Cas[];
const of = (name: string) => {
  const c = cas.find((x) => x.name === name) as Cas;
  return recoveryWeek(c.activities, c.daily, c.today);
};

describe("récup sur 7 nuits", () => {
  it.each(cas)("conclut comme le Kotlin : $name", (c) => {
    const r = recoveryWeek(c.activities, c.daily, c.today);
    if (c.result === null) return expect(r).toBeNull();
    const { score, ...rest } = r as RecoveryWeek;
    const { score: attendu, ...reste } = c.result;
    expect(rest).toEqual(reste);
    if (attendu === null) expect(score).toBeNull();
    else expect(score).toBeCloseTo(attendu, 9);
  });

  it("classe selon la moyenne et le nombre de nuits basses", () => {
    expect(of("normale")?.state).toBe("normal");
    expect(of("une nuit basse")?.state).toBe("normal");
    expect(of("une nuit basse")?.low).toHaveLength(1);
    expect(of("deux nuits basses")?.state).toBe("watch");
    expect(of("trois nuits basses")?.state).toBe("degraded");
    // Aucune nuit basse, mais une semaine entière un peu en dessous.
    expect(of("semaine molle")).toMatchObject({ state: "watch", low: [] });
  });

  it("gère les manques sans jamais compter 0", () => {
    expect(of("trois nuits")?.state).toBe("short");
    expect(of("quatre nuits")?.state).not.toBe("short");
    expect(of("base courte")).toBeNull();
    expect(of("base de 14 nuits")).not.toBeNull();
    expect(of("aucune nuit")).toBeNull();
    expect(of("trous")?.nights[1]).toMatchObject({ hrv: "–", sleep: "–", restingHr: "–", low: false });
    expect(of("sans VFC")?.lines[0]).toMatchObject({ value: "–", usual: "–" });
    expect(of("nuit du jour absente, mois à cheval")?.period).toBe("Nuits du 26 févr au 4 mars");
  });
});
