import { invoke } from "@tauri-apps/api/core";

/** La base est chiffrée (SQLCipher) et ouverte côté Rust : le webview n'envoie que des commandes métier, jamais de SQL. */
export interface EtatSource { total: number; dernier: string | null }

export async function etatSource(source: "garmin" | "nolio" | "strava"): Promise<EtatSource> {
  const l = await invoke<{ n?: number; dernier?: string | null }>("depot_etat_source", { source });
  return { total: l?.n ?? 0, dernier: l?.dernier ?? null };
}

/** [version de SQLite, version de SQLCipher] */
export const infos = () => invoke<[string, string]>("db_infos");
