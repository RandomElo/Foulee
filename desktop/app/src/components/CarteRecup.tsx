import { useState } from "react";
import { ChevronRight } from "lucide-react";
import type { RecoveryState, RecoveryWeek } from "@foulee/core";
import { Modal } from "./Modal";

const FOND: Record<RecoveryState, string> = { normal: "bg-mint text-fill-ink", watch: "bg-yellow text-fill-ink", degraded: "bg-pink text-fill-ink", short: "bg-track text-muted" };

/** La semaine de nuits en texte : chaque valeur à côté de son habituel. Un clic ouvre les nuits une par une. */
export function CarteRecup({ recup, className = "" }: { recup: RecoveryWeek; className?: string }) {
  const [ouvert, setOuvert] = useState(false);
  return (
    <>
      <button type="button" className={`card block w-full text-left ${className}`} aria-haspopup="dialog" onClick={() => setOuvert(true)}>
        <span className="flex flex-wrap items-center gap-x-3 gap-y-1">
          <span className="title whitespace-nowrap">Récup · 7 nuits</span>
          <span className={`whitespace-nowrap rounded-full border-[length:var(--outline)] border-line px-2.5 text-sm font-extrabold ${FOND[recup.state]}`}>{recup.stateLabel}</span>
          <ChevronRight size={18} className="ml-auto" aria-hidden />
        </span>
        <span className="sub mt-1 block">{recup.period}</span>
        <span className="mt-2.5 grid items-baseline grid-cols-[max-content_max-content_max-content] gap-x-3 gap-y-1 text-sm min-[700px]:gap-x-8 min-[700px]:text-base">
          {recup.lines.map((l) => (
            <span key={l.label} className="contents">
              <span className="whitespace-nowrap">{l.label}</span>
              <b className="whitespace-nowrap text-right font-black tabular-nums">{l.value}</b>
              <span className="sub whitespace-nowrap tabular-nums">habituel {l.usual}</span>
            </span>
          ))}
        </span>
        {recup.low.length > 0 ? (
          <span className="mt-2.5 block text-sm min-[700px]:text-base">
            {recup.low.map((n) => <span key={n} className="block whitespace-nowrap">Nuit basse : {n}</span>)}
          </span>
        ) : null}
      </button>

      {ouvert ? (
        <Modal title="Nuit par nuit" subtitle={recup.period} onClose={() => setOuvert(false)}>
          <table className="w-full border-collapse text-sm tabular-nums">
            <thead>
              <tr className="sub text-left">
                {["Nuit", "VFC", "FC repos", "Sommeil"].map((t) => <th key={t} scope="col" className="whitespace-nowrap py-1.5 font-semibold">{t}</th>)}
              </tr>
            </thead>
            <tbody>
              {recup.nights.map((n) => (
                <tr key={n.date} className={n.low ? "font-black" : ""}>
                  <th scope="row" className="whitespace-nowrap py-1.5 text-left">{n.day}{n.low ? <span className="sr-only"> (nuit basse)</span> : null}</th>
                  <td className="whitespace-nowrap">{n.hrv}</td>
                  <td className="whitespace-nowrap">{n.restingHr}</td>
                  <td className="whitespace-nowrap">{n.sleep}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </Modal>
      ) : null}
    </>
  );
}
