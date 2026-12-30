// « Tout effacer » vide toutes les tables du schéma réel (migrations de base.rs), traces comprise.
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import { describe, expect, it, vi } from "vitest";

const rust = readFileSync(new URL("../../src-tauri/src/base.rs", import.meta.url), "utf8");
const bloc = rust.slice(rust.indexOf("const MIGRATIONS"), rust.indexOf("];", rust.indexOf("const MIGRATIONS")));
const db = new DatabaseSync(":memory:");
db.exec("PRAGMA foreign_keys = ON");
for (const m of bloc.matchAll(/"((?:[^"\\]|\\.)*)"\s*,/g)) db.exec(m[1] as string);

vi.mock("@tauri-apps/api/core", () => ({
  invoke: async (_: string, args: { lot: { sql: string; params: [] }[] }) => { for (const o of args.lot) db.prepare(o.sql).run(...o.params); return 0; },
}));
const { tauriRepo } = await import("./tauri");

const tables = () => db.prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'").all().map((r) => r.name as string);
const compte = (t: string) => Number(db.prepare(`SELECT count(*) AS n FROM ${t}`).get()!.n);

describe("tout effacer", () => {
  it("aucune ligne ne reste, quelle que soit la table", async () => {
    db.exec(`INSERT INTO reglages VALUES ('a', 'b');
      INSERT INTO activities (id, source, external_id, start_local, type) VALUES (1, 'garmin', '1', '2026-11-01 08:00:00', 'running');
      INSERT INTO laps (activity_id, idx) VALUES (1, 0); INSERT INTO lap_roles VALUES (1, 0, 'WORK');
      INSERT INTO daily (date) VALUES ('2026-11-01'); INSERT INTO feelings (activity_id, answered_at) VALUES (1, 'x');
      INSERT INTO nolio_evenements (id, genre, date, lu_le) VALUES ('1', 'prevu', '2026-11-01', 'x');
      INSERT INTO strava_activites (id, sport, debut, debut_local, lu_le) VALUES ('1', 'Run', 'x', 'x', 'x');
      INSERT INTO traces VALUES (1, '[]');`);
    for (const t of tables()) expect(compte(t), `${t} remplie avant`).toBeGreaterThan(0);
    await tauriRepo.resetAll();
    for (const t of tables()) expect(compte(t), t).toBe(0);
  });
});
