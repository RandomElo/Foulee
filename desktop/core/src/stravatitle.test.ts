import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { analyze, type Lap } from "./intervals";
import { parseStravaTitle, resolveTitle } from "./stravatitle";
import { APPENDED, SIGNATURE } from "./stravatext";

/** Ce que le Kotlin conclut des mêmes titres (banc : ./run.sh strava-synth <fichier>). */
const cas = JSON.parse(readFileSync(new URL("../fixtures/stravatitle.json", import.meta.url), "utf8")) as
  { name: string; title: string; description: string; labels: string[]; laps: Lap[]; kotlin: string | null }[];

describe("titre Strava : parité avec le Kotlin", () => {
  it.each(cas)("$name", (c) => {
    const laps = c.laps.length > 0 ? analyze(c.laps) : null;
    expect(resolveTitle(laps, null, parseStravaTitle(c.title, c.description, c.labels))).toBe(c.kotlin);
  });
});

describe("titre Strava et signature", () => {
  const titre = "Spé 5 km - 5 x 1000 m";
  it("ignore le titre d'un texte écrit par l'appli", () => {
    expect(parseStravaTitle(titre, `Charge 14,9/20\n${SIGNATURE}`)).toBeNull();
  });
  it("garde le titre quand les chiffres sont ajoutés sous ta description", () => {
    expect(parseStravaTitle(titre, `Récup : 30 sec\n\nCharge 14,9/20\n${APPENDED}`)).toEqual(parseStravaTitle(titre, "Récup : 30 sec"));
  });
});
