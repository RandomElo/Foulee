import { useCallback, useEffect, useRef, useState } from "react";
import { garmin, type Point } from "../garmin";
import { texteErreur } from "./format";

const DELAI_MAX = 3 * 60_000;
let dernierJeton = Date.now();

/** Les parcours des séances affichées, en fond : combien on en attend et depuis quand, avec un délai maximum et « passer ». */
export function useParcours(ids: number[]) {
  const [parcours, setParcours] = useState<Map<number, Point[]>>(new Map());
  const [depuis, setDepuis] = useState<number | null>(null);
  const [erreur, setErreur] = useState<string | null>(null);
  const [maintenant, setMaintenant] = useState(() => Date.now());
  const demandes = useRef(new Set<number>());
  const recus = useRef(new Set<number>());
  const course = useRef<{ jeton: number; minuteur: ReturnType<typeof setTimeout> } | null>(null);

  const arreter = useCallback(() => {
    const c = course.current;
    if (!c) return;
    course.current = null;
    clearTimeout(c.minuteur);
    void garmin.annulerParcours(c.jeton).catch(() => undefined);
    setDepuis(null);
  }, []);
  // En quittant l'écran, la lecture s'arrête.
  useEffect(() => () => { arreter(); demandes.current.clear(); }, [arreter]);

  const cle = ids.join(",");
  useEffect(() => {
    const voulus = cle ? cle.split(",").map(Number) : [];
    // Seule une séance nouvelle relance une lecture (classer en retire une : rien à refaire, et « Passer » reste acquis).
    if (voulus.every((id) => demandes.current.has(id))) return;
    voulus.forEach((id) => demandes.current.add(id));
    arreter();
    const jeton = ++dernierJeton;
    const finir = (message: string | null) => {
      if (course.current?.jeton !== jeton) return;
      clearTimeout(course.current.minuteur);
      course.current = null;
      setDepuis(null);
      setErreur(message);
    };
    course.current = { jeton, minuteur: setTimeout(() => { void garmin.annulerParcours(jeton).catch(() => undefined); finir("trop long, reviens plus tard"); }, DELAI_MAX) };
    setDepuis(Date.now());
    setMaintenant(Date.now());
    setErreur(null);
    garmin
      .parcours(voulus.filter((id) => !recus.current.has(id)), jeton, (id, points) => { recus.current.add(id); setParcours((m) => new Map(m).set(id, points)); })
      .then(() => finir(null), (e) => finir(texteErreur(e)));
  }, [cle, arreter]);

  useEffect(() => {
    if (depuis === null) return;
    const t = setInterval(() => setMaintenant(Date.now()), 1000);
    return () => clearInterval(t);
  }, [depuis]);

  const restants = ids.filter((id) => !parcours.has(id)).length;
  return { parcours, erreur, attente: depuis !== null && restants > 0 ? { restants, depuis: Math.max(0, maintenant - depuis) } : null, passer: arreter };
}
