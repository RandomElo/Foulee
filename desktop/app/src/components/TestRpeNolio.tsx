import { useEffect, useRef, useState } from "react";
import { isRun } from "@foulee/core";
import { useData } from "../DataProvider";
import { fmtDayShort, fmtTime, texteErreur } from "../lib/format";
import { envoiPassable, nolio } from "../ipc/nolio";
import { titleOf } from "../screens/Activites";

const CHAMP = "rounded-lg border-[length:var(--outline)] border-line bg-card px-2.5 py-1.5";

/** Essai de l'envoi du RPE : écrit vraiment la valeur sur la séance Nolio choisie, après confirmation, puis l'appli la relit. */
export function TestRpeNolio() {
  const { data } = useData();
  const courses = data.seances.filter((s) => isRun(s) && s.source !== "demo").sort((a, b) => b.startLocal.localeCompare(a.startLocal)).slice(0, 10);
  const [id, setId] = useState<number | null>(null);
  const [saisi, setSaisi] = useState<number | null>(null);
  /** Ce qui sera écrit, figé au moment de la demande de confirmation. */
  const [demande, setDemande] = useState<{ date: string; heure: string | null; rpe: number; nom: string } | null>(null);
  const [attente, setAttente] = useState<number | null>(null);
  const [message, setMessage] = useState<{ ok: boolean; texte: string } | null>(null);
  const passer = useRef<(() => void) | null>(null);
  useEffect(() => {
    if (attente === null) return;
    const t = setTimeout(() => setAttente(attente + 1), 1000);
    return () => clearTimeout(t);
  }, [attente]);
  const seance = courses.find((s) => s.id === id) ?? courses[0];
  if (!seance) return <p className="sub m-0">Aucune course à essayer.</p>;
  // Rien de présélectionné : seulement ce qu'on a choisi, ou le ressenti déjà saisi pour cette séance.
  const rpe = saisi ?? data.feelings.find((f) => f.activityId === seance.id)?.rpe ?? null;
  const nomDe = (s: typeof seance) => `${fmtDayShort(s.startLocal.slice(0, 10))} ${fmtTime(s.startLocal)} · ${titleOf(s)}`;
  const envoyer = async () => {
    if (!demande) return;
    setAttente(0); setMessage(null);
    const envoi = envoiPassable(() => nolio.envoyerRpe(demande.date, demande.heure, demande.rpe), () => nolio.annuler());
    passer.current = envoi.passer;
    try {
      await envoi.fin;
      setMessage({ ok: true, texte: `RPE ${demande.rpe} enregistré sur Nolio et relu.` });
    } catch (e) { setMessage({ ok: false, texte: texteErreur(e) }); }
    finally { setAttente(null); setDemande(null); }
  };
  return (
    <>
      <p className="sub mb-2 mt-0">Écrit vraiment cette valeur sur ta séance Nolio.</p>
      <div className="flex flex-wrap items-center gap-2">
        <select className={`${CHAMP} min-w-0 flex-1`} aria-label="Séance" value={seance.id} disabled={demande !== null} onChange={(e) => { setId(Number(e.target.value)); setSaisi(null); setMessage(null); }}>
          {courses.map((s) => <option key={s.id} value={s.id}>{nomDe(s)}</option>)}
        </select>
        <select className={CHAMP} aria-label="RPE" value={rpe ?? ""} disabled={demande !== null} onChange={(e) => { setSaisi(Number(e.target.value)); setMessage(null); }}>
          <option value="" disabled>RPE ?</option>
          {[1, 2, 3, 4, 5, 6, 7, 8, 9, 10].map((v) => <option key={v} value={v}>RPE {v}</option>)}
        </select>
        {demande ? null : (
          <button className="btn disabled:opacity-50" disabled={rpe === null}
            onClick={() => { if (rpe === null) return; setMessage(null); setDemande({ date: seance.startLocal.slice(0, 10), heure: seance.startLocal.slice(11, 16) || null, rpe, nom: nomDe(seance) }); }}>Tester</button>
        )}
      </div>
      {demande ? (
        <div className="mt-2 flex flex-wrap items-center gap-2">
          {attente === null ? (
            <>
              <b>Envoyer RPE {demande.rpe} sur « {demande.nom} » ?</b>
              <button className="btn btn-main" onClick={envoyer}>Confirmer l'envoi</button>
              <button className="btn" onClick={() => setDemande(null)}>Annuler</button>
            </>
          ) : (
            <>
              <span role="status">Envoi à Nolio · {attente} s</span>
              <button className="btn" onClick={() => passer.current?.()}>Passer</button>
            </>
          )}
        </div>
      ) : null}
      {message ? <p className="mb-0 mt-2 font-bold" role={message.ok ? "status" : "alert"}>{message.texte}</p> : null}
    </>
  );
}
