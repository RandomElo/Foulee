// Pour les tests : les commandes de depot.rs rejouées sur un SQLite en mémoire, avec les VRAIES migrations (base.rs) et le VRAI SQL (depot.rs),
// lus dans le source Rust. Les requêtes sont ainsi vérifiées contre le schéma réel ; SQLite simple à la place de SQLCipher, même dialecte.
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";

const source = (f: string) => readFileSync(new URL(`../../src-tauri/src/${f}`, import.meta.url), "utf8");
const base = source("base.rs");
const bloc = base.slice(base.indexOf("const MIGRATIONS"), base.indexOf("];", base.indexOf("const MIGRATIONS")));
export const MIGRATIONS = [...bloc.matchAll(/"((?:[^"\\]|\\.)*)"\s*,/g)].map((m) => m[1] as string);

const depot = source("depot.rs");
const SQL = Object.fromEntries([...depot.matchAll(/pub const (\w+): &str =\s*"((?:[^"\\]|\\.)*)";/g)].map((m) => [m[1], m[2]])) as Record<string, string>;
const TABLES = [...(depot.match(/TABLES_A_VIDER: &\[&str\] = &\[(.*?)\];/s)?.[1] ?? "").matchAll(/"(\w+)"/g)].map((m) => m[1] as string);

export function baseNeuve(): DatabaseSync {
  const db = new DatabaseSync(":memory:");
  db.exec("PRAGMA foreign_keys = ON");
  for (const m of MIGRATIONS) db.exec(m);
  return db;
}

type V = string | number | null;

export function commande(db: DatabaseSync, cmd: string, args: any = {}): unknown {
  const lire = (nom: string, ...p: V[]) => db.prepare(SQL[nom]!).all(...p).map((r) => ({ ...r }));
  const ecrire = (nom: string, ...p: V[]) => void db.prepare(SQL[nom]!).run(...p);
  const transaction = (f: () => void) => {
    db.exec("BEGIN");
    try { f(); db.exec("COMMIT"); } catch (e) { db.exec("ROLLBACK"); throw e; }
  };
  switch (cmd) {
    case "depot_charger":
      return { activities: lire("LIRE_SEANCES"), laps: lire("LIRE_TOURS"), roles: lire("LIRE_ROLES"), daily: lire("LIRE_JOURS"), feelings: lire("LIRE_RESSENTIS"), nolio: lire("LIRE_NOLIO"), strava: lire("LIRE_STRAVA") };
    case "depot_role_definir":
      return args.role === null ? ecrire("ROLE_RETIRER", args.activityId, args.idx) : ecrire("ROLE_DEFINIR", args.activityId, args.idx, args.role);
    case "depot_roles_effacer": return ecrire("ROLES_EFFACER", args.activityId);
    case "depot_categorie_definir": return ecrire("CATEGORIE_DEFINIR", args.categorie, args.activityId);
    case "depot_ressenti_enregistrer": {
      const f = args.ressenti;
      return ecrire("RESSENTI_ENREGISTRER", f.activityId, f.rpe, f.legs, f.pain, f.note, f.answeredAt);
    }
    case "depot_reglage_lire": return (lire("REGLAGE_LIRE", args.cle)[0]?.valeur as string | undefined) ?? null;
    case "depot_reglage_ecrire": return ecrire("REGLAGE_ECRIRE", args.cle, args.valeur);
    case "depot_tout_effacer": return transaction(() => TABLES.forEach((t) => db.exec(`DELETE FROM ${t}`)));
    case "depot_demo_charger":
      return transaction(() => {
        for (const [nom, lignes] of [["DEMO_SEANCE", args.demo.seances], ["DEMO_TOUR", args.demo.tours], ["DEMO_JOUR", args.demo.jours], ["DEMO_RESSENTI", args.demo.ressentis]] as [string, V[][]][]) {
          for (const l of lignes) ecrire(nom, ...l);
        }
      });
    default: throw new Error(`commande inconnue : ${cmd}`);
  }
}
