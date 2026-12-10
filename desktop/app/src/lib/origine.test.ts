import { describe, expect, it } from "vitest";
import { origineDe } from "./origine";

describe("origineDe", () => {
  it("revient à l'écran qui a ouvert la fiche, paramètres compris", () => {
    expect(origineDe({ depuis: "/a-classer" })).toEqual({ to: "/a-classer", libelle: "À classer", connue: true });
    expect(origineDe({ depuis: "/" })).toEqual({ to: "/", libelle: "Accueil", connue: true });
    expect(origineDe({ depuis: "/activites?semaine=2026-11-23" })).toEqual({ to: "/activites?semaine=2026-11-23", libelle: "Activités", connue: true });
  });
  it("mène à Activités quand l'origine est absente ou inconnue", () => {
    for (const state of [null, undefined, {}, { depuis: 3 }, { depuis: "/inconnu" }]) expect(origineDe(state)).toEqual({ to: "/activites", libelle: "Activités", connue: false });
  });
});
