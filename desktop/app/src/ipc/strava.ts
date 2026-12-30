import { invoke } from "@tauri-apps/api/core";
import { dansTauri } from "./runtime";
import { listen } from "@tauri-apps/api/event";
import { etatSource } from "./base";

export interface BilanStrava { pages: number; nouvelles: number; modifiees: number; ignorees: string[] }
export interface EtatStrava { total: number; dernier: string | null }

interface Api {
  etat(): Promise<EtatStrava>;
  /** Saisit l'e-mail dans le navigateur de l'appli (sans fenêtre) et demande le code à usage unique. « code » : Strava l'a envoyé par e-mail ; « ok » : déjà connecté. */
  connecter(email: string): Promise<"ok" | "code">;
  /** Termine la connexion avec le code reçu par e-mail. */
  envoyerCode(code: string): Promise<void>;
  /** Abandonne une connexion en attente du code. */
  abandonner(): Promise<void>;
  /** `complet` : toute la liste ; sinon seulement les pages récentes. */
  synchroniser(complet: boolean, onProgress: (page: number, pages: number) => void): Promise<BilanStrava>;
  annuler(): Promise<void>;
}

const tauri: Api = {
  etat: () => etatSource("strava"),
  connecter: (email) => invoke<"ok" | "code">("strava_connecter", { email }),
  envoyerCode: (code) => invoke<void>("strava_code", { code }),
  abandonner: () => invoke<void>("strava_abandonner"),
  async synchroniser(complet, onProgress) {
    const off = await listen<{ recus: number; total: number }>("strava-progression", (e) => onProgress(e.payload.recus, e.payload.total));
    try { return await invoke<BilanStrava>("strava_synchroniser", { complet }); } finally { off(); }
  },
  annuler: () => invoke<void>("strava_annuler"),
};

/** Navigateur web (développement seulement) : pas de pilotage possible, on le dit au lieu de faire semblant. */
const absent: Api = {
  etat: async () => ({ total: 0, dernier: null }),
  connecter: async () => { throw new Error("disponible seulement dans l'application"); },
  envoyerCode: async () => { throw new Error("disponible seulement dans l'application"); },
  abandonner: async () => undefined,
  synchroniser: async () => { throw new Error("disponible seulement dans l'application"); },
  annuler: async () => undefined,
};

export const strava: Api = dansTauri || !import.meta.env.DEV ? tauri : absent;

/** Une phrase pour le bilan d'une lecture. */
export function resumeBilanStrava(b: BilanStrava): string {
  const base = b.nouvelles + b.modifiees === 0 ? "Déjà à jour." : `${b.nouvelles} nouvelle${b.nouvelles > 1 ? "s" : ""}, ${b.modifiees} modifiée${b.modifiees > 1 ? "s" : ""}.`;
  return b.ignorees.length === 0 ? base : `${base} ${b.ignorees.length} activité${b.ignorees.length > 1 ? "s" : ""} illisible${b.ignorees.length > 1 ? "s" : ""}, ignorée${b.ignorees.length > 1 ? "s" : ""}.`;
}
