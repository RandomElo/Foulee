// « Aujourd'hui » à 00 h 30 à Paris : la date locale, pas la date UTC (encore la veille). Horloge injectée.
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";
import { localToday } from "./format";

const fuseau = process.env.TZ;
beforeAll(() => { process.env.TZ = "Europe/Paris"; vi.useFakeTimers(); });
afterAll(() => { vi.useRealTimers(); if (fuseau === undefined) delete process.env.TZ; else process.env.TZ = fuseau; });

describe("aujourd'hui", () => {
  it.each([["2026-11-09T23:30:00Z", "2026-11-10"], ["2026-07-09T22:30:00Z", "2026-07-10"], ["2026-11-09T22:59:00Z", "2026-11-09"], ["2026-12-31T23:30:00Z", "2027-01-01"]])("%s donne %s", (instant, jour) => {
    vi.setSystemTime(new Date(instant));
    expect(localToday()).toBe(jour);
  });
});
