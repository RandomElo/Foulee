import { describe, expect, it } from "vitest";
import { valeurLue } from "./CarteCourbe";
import type { Serie } from "./Courbe";

const serie: Serie = [["2026-11-09", 40], ["2026-11-10", null], ["2026-11-11", 48], ["2026-11-12", null]];
const court = (v: number) => `${v}`;
const long = (v: number) => `${v} / 10`;

describe("valeur à côté du titre", () => {
  it("donne la dernière valeur connue sans survol, ou quand le jour survolé est hors de la série", () => {
    expect(valeurLue(serie, null, 1, court, long)).toBe("48");
    expect(valeurLue(serie, "2026-10-01", 1, court, long)).toBe("48");
  });
  it("donne le jour survolé, avec le maximum de l'échelle, et dit quand il est vide", () => {
    expect(valeurLue(serie, "2026-11-09", 1, court, long)).toMatch(/9.*: 40 \/ 10$/);
    expect(valeurLue(serie, "2026-11-10", 1, court)).toMatch(/pas de donnée$/);
  });
  it("n'invente rien sans donnée", () => {
    expect(valeurLue([["2026-11-09", null]], null, 1, court)).toBe("–");
  });
});
