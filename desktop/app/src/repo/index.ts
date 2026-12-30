import { dansTauri } from "../ipc/runtime";
import { createMemoryRepo } from "./memory";
import { tauriRepo } from "./tauri";
import type { Repo } from "./types";


/** Dans l'application : la base chiffrée. Dans un navigateur (développement seulement) : la mémoire avec des données de démonstration. */
export const repo: Repo = dansTauri || !import.meta.env.DEV ? tauriRepo : createMemoryRepo();
export type { Donnees, Feeling, Repo, Seance } from "./types";
