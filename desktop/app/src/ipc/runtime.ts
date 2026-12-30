/** Vrai dans l'application ; faux dans un navigateur (développement et tests). */
export const dansTauri = typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;
