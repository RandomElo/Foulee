import { describe, expect, it } from "vitest";
import { tracer } from "./parcours";

describe("tracer", () => {
  it("garde les proportions, met le nord en haut et centre le dessin", () => {
    // À l'équateur : deux fois plus large (est-ouest) que haut.
    expect(tracer([[0, 0], [0.01, 0], [0.01, 0.02]], 100, 10)).toEqual([[10, 70], [10, 30], [90, 30]]);
  });
  it("ne dessine rien sans parcours", () => {
    expect(tracer([])).toBeNull();
    expect(tracer([[48, 2]])).toBeNull();
    expect(tracer([[48, 2], [48, 2]])).toBeNull();
  });
});
