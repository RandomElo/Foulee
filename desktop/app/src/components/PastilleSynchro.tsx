import { useCallback, useState } from "react";
import { useHorloge, useSynchro } from "../lib/useSynchro";
import { duree, enCoursDe, etapeDe, NOM_SOURCE, resumeSynchro, SOURCES, synchro } from "../synchro";
import { Modal } from "./Modal";

/** L'état de la synchronisation dans le bandeau ; un clic ouvre le détail, une ligne par source avec « Passer ». */
export function PastilleSynchro() {
  const etats = useSynchro();
  const maintenant = useHorloge(etats);
  const [ouvert, setOuvert] = useState(false);
  // Stable : la modale reprendrait le focus à chaque seconde sinon.
  const fermer = useCallback(() => setOuvert(false), []);
  const resume = resumeSynchro(etats, maintenant);
  if (resume === null) return null;
  return (
    <>
      <button className="btn btn-small max-w-full tabular-nums" aria-haspopup="dialog" onClick={() => setOuvert(true)}><span className="truncate">{resume}</span></button>
      {ouvert ? (
        <Modal title="Synchronisation" onClose={fermer}>
          {SOURCES.filter((id) => etats[id].phase !== "repos").map((id) => {
            const e = etats[id];
            return (
              <div key={id} className="flex items-center justify-between gap-3 border-b-2 border-track py-3 text-ink last:border-b-0">
                <div className="min-w-0">
                  <b className="font-black uppercase">{NOM_SOURCE[id]}</b>
                  <span className={`block tabular-nums ${e.phase === "echec" ? "font-bold text-bad" : "sub"}`}>{enCoursDe(e) ? `${etapeDe(e)} · ${duree(maintenant - e.depuis)}` : e.message}</span>
                </div>
                {enCoursDe(e) ? <button className="btn btn-small" onClick={() => synchro.passer(id)}>Passer</button> : null}
              </div>
            );
          })}
        </Modal>
      ) : null}
    </>
  );
}
