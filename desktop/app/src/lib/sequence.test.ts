import { describe, expect, it } from "vitest";
import { sequence } from "./sequence";

describe("sequence", () => {
  it("seul le dernier chargement demandé reste valable", () => {
    const suivant = sequence();
    const ancien = suivant();
    expect(ancien()).toBe(true);
    const recent = suivant();
    expect(ancien()).toBe(false);
    expect(recent()).toBe(true);
  });
});
