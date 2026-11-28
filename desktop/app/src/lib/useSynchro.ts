import { useEffect, useState, useSyncExternalStore } from "react";
import { enCoursDe, SOURCES, synchro, type Etats } from "../synchro";

export const useSynchro = (): Etats => useSyncExternalStore(synchro.abonner, synchro.etats);

/** L'heure, rafraîchie chaque seconde tant qu'une source est attendue (pour dire depuis combien de temps). */
export function useHorloge(etats: Etats): number {
  const [maintenant, setMaintenant] = useState(() => Date.now());
  const actif = SOURCES.some((id) => enCoursDe(etats[id]));
  useEffect(() => {
    if (!actif) return;
    const t = setInterval(() => setMaintenant(Date.now()), 1000);
    return () => clearInterval(t);
  }, [actif]);
  return maintenant;
}
