import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { PALETTES, resolveTheme, type Family, type Mode } from "./theme/themes";

const lire = (chemin: string) => readFileSync(new URL(chemin, import.meta.url), "utf8");

describe("le squelette avant le JavaScript", () => {
  it("pose le même thème que l'application, quel que soit le choix en cache", () => {
    const script = new Function("localStorage", "window", "document", lire("../public/theme-demarrage.js"));
    const poser = (cache: string | null, sombre: boolean) => {
      const document = { documentElement: { dataset: {} as Record<string, string> } };
      script({ getItem: () => cache }, { matchMedia: () => ({ matches: sombre }) }, document);
      return document.documentElement.dataset.theme;
    };
    for (const sombre of [false, true]) {
      for (const family of ["foulee", "neo"] as Family[]) {
        for (const mode of ["auto", "light", "dark"] as Mode[]) expect(poser(JSON.stringify({ family, mode }), sombre)).toBe(resolveTheme(family, mode, sombre));
      }
      expect(poser(null, sombre)).toBe("neo-light");
      expect(poser("illisible", sombre)).toBe("neo-light");
    }
  });

  it("a les couleurs de chaque thème, et la fenêtre celle du thème par défaut", () => {
    const html = lire("../index.html");
    for (const p of Object.values(PALETTES)) {
      const regle = html.split("\n").find((l) => l.includes(`[data-theme="${p.id}"] {`)) ?? "";
      for (const [nom, valeur] of Object.entries({ "--c-page": p.page, "--c-card": p.card, "--c-line": p.line, "--c-band": p.band, "--c-on-band": p.onBand, "--c-shadow": p.shadow, "--outline": `${p.outline}px`, "--offset": `${p.offset}px`, "--radius": `${p.radius}px` })) expect(regle).toContain(`${nom}: ${valeur};`);
    }
    expect(lire("../src-tauri/tauri.conf.json")).toContain(`"backgroundColor": "${PALETTES["neo-light"].page}"`);
  });
});
