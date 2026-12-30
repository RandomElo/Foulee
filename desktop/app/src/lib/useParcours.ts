import { useCallback, useEffect, useRef, useState } from "react";
import { garmin, type Point } from "../ipc/garmin";
import { texteErreur } from "./format";

export const DELAI_MAX = 3 * 60_000;
let dernierJeton = Date.now();

/** Les tracés déjà reçus, par id d'activité (vide : pas de GPS). Gardés tant que l'appli tourne : revenir sur un écran ne relit rien. */
const cache = new Map<number, Point[]>();
/** Après « Tout effacer » : les ids peuvent resservir pour d'autres séances. */
export const viderParcours = (): void => cache.clear();

/** Les parcours des séances affichées, en fond : combien on en attend et depuis quand, avec un délai maximum et « passer ». */
export function useParcours(ids: number[]) {
  const [, setRecus] = useState(0);
  const [depuis, setDepuis] = useState<number | null>(null);
  /** Vrai quand plus rien n'arrivera (fini, échoué ou passé) : un tracé absent n'est alors plus attendu. */
  const [clos, setClos] = useState(false);
  const [erreur, setErreur] = useState<string | null>(null);
  const [maintenant, setMaintenant] = useState(() => Date.now());
  const demandes = useRef(new Set<number>());
  const course = useRef<{ jeton: number; minuteur: ReturnType<typeof setTimeout> } | null>(null);

  const arreter = useCallback(() => {
    const c = course.current;
    if (!c) return;
    course.current = null;
    clearTimeout(c.minuteur);
    void garmin.annulerParcours(c.jeton).catch(() => undefined);
    setDepuis(null);
    setClos(true);
  }, []);
  // En quittant l'écran, la lecture s'arrête.
  useEffect(() => () => { arreter(); demandes.current.clear(); }, [arreter]);

  const cle = ids.join(",");
  useEffect(() => {
    const manquants = (cle ? cle.split(",").map(Number) : []).filter((id) => !cache.has(id));
    // Seule une séance nouvelle relance une lecture (classer en retire une : rien à refaire, et « Passer » reste acquis).
    if (manquants.every((id) => demandes.current.has(id))) return;
    manquants.forEach((id) => demandes.current.add(id));
    arreter();
    const jeton = ++dernierJeton;
    const finir = (message: string | null) => {
      if (course.current?.jeton !== jeton) return;
      clearTimeout(course.current.minuteur);
      course.current = null;
      setDepuis(null);
      setClos(true);
      setErreur(message);
    };
    course.current = { jeton, minuteur: setTimeout(() => { void garmin.annulerParcours(jeton).catch(() => undefined); finir("trop long, reviens plus tard"); }, DELAI_MAX) };
    setDepuis(Date.now());
    setMaintenant(Date.now());
    setClos(false);
    setErreur(null);
    garmin
      .parcours(manquants, jeton, (id, points) => { cache.set(id, points); setRecus((n) => n + 1); })
      .then(() => finir(null), (e) => finir(texteErreur(e)));
  }, [cle, arreter]);

  useEffect(() => {
    if (depuis === null) return;
    const t = setInterval(() => setMaintenant(Date.now()), 1000);
    return () => clearInterval(t);
  }, [depuis]);

  const restants = ids.filter((id) => !cache.has(id)).length;
  return {
    parcours: cache as ReadonlyMap<number, Point[]>,
    enAttente: !clos,
    erreur,
    attente: depuis !== null && restants > 0 ? { restants, depuis: Math.max(0, maintenant - depuis) } : null,
    passer: arreter,
  };
}
