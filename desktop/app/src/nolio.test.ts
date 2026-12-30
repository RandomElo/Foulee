import { describe, expect, it } from "vitest";
import { envoiPassable, resumeBilan } from "./ipc/nolio";

describe("resumeBilan", () => {
  it("dit « à jour » quand rien n'a changé", () => {
    expect(resumeBilan({ fenetres: 17, nouveaux: 0, modifies: 0, erreurs: [] })).toBe("Déjà à jour.");
  });
  it("accorde au singulier et au pluriel", () => {
    expect(resumeBilan({ fenetres: 1, nouveaux: 1, modifies: 1, erreurs: [] })).toBe("1 nouveau, 1 modifié.");
    expect(resumeBilan({ fenetres: 1, nouveaux: 12, modifies: 3, erreurs: [] })).toBe("12 nouveaux, 3 modifiés.");
  });
  it("compte les fiches illisibles et donne la cause de la première", () => {
    expect(resumeBilan({ fenetres: 1, nouveaux: 0, modifies: 0, erreurs: ["tp-1 : HTTP 500"] })).toBe("Déjà à jour. 1 fiche illisible, relis plus tard. Première : tp-1 : HTTP 500");
    expect(resumeBilan({ fenetres: 1, nouveaux: 2, modifies: 0, erreurs: ["a", "b"] })).toBe("2 nouveaux, 0 modifié. 2 fiches illisibles, relis plus tard. Première : a");
  });
});

describe("option d'envoi du RPE", () => {
  it("est éteinte par défaut puis garde le choix", async () => {
    const { optionRpe } = await import("./ipc/nolio");
    expect(await optionRpe.lire()).toBe(false);
    await optionRpe.ecrire(true);
    expect(await optionRpe.lire()).toBe(true);
    await optionRpe.ecrire(false);
    expect(await optionRpe.lire()).toBe(false);
  });
});

describe("envoi du RPE", () => {
  it("passé : l'annulation est demandée et l'attente s'arrête", async () => {
    let annulations = 0;
    const envoi = envoiPassable(() => new Promise(() => undefined), async () => { annulations++; });
    envoi.passer();
    await expect(envoi.fin).rejects.toThrow("Passé.");
    expect(annulations).toBe(1);
  });

  it("s'arrête seul après le délai, et ne coupe rien quand il réussit", async () => {
    let annulations = 0;
    const annuler = async () => { annulations++; };
    await expect(envoiPassable(() => new Promise(() => undefined), annuler, 5).fin).rejects.toThrow("Trop long.");
    await envoiPassable(async () => undefined, annuler, 5).fin;
    await new Promise((r) => setTimeout(r, 15));
    expect(annulations).toBe(1);
  });
});
