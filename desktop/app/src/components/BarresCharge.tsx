import { useState } from "react";
import { indexDeDate, joursParZone, LOAD_ZONES, loadZoneOf, ZONE_BOUNDS, type JourCharge } from "@foulee/core";
import { bougerCurseur, type Serie } from "./Courbe";
import { fmtDayMonth, fmtNum } from "../lib/format";

const couleur = (zone: number) => `var(--zone-${zone})`;
const H = 120;

/** « Ma progression » du téléphone : une barre par jour (charge globale sur 20) de la couleur de sa zone, grise sans donnée de la montre. */
export function BarresCharge({ jours, curseur, onCurseur }: { jours: JourCharge[]; curseur: string | null; onCurseur: (d: string | null) => void }) {
  const [aLeFocus, setFocus] = useState(false);
  const serie: Serie = jours.map((j) => [j.date, j.total]);
  const survol = indexDeDate(serie, curseur);
  // Sans survol : le dernier jour connu, comme sur le téléphone.
  const lu = jours[survol >= 0 ? survol : serie.reduce((m, p, i) => (p[1] !== null ? i : m), -1)];
  if (!jours.some((j) => j.total !== null)) return <p className="sub mb-0 mt-3">Pas encore assez de données pour retracer ta forme.</p>;
  const n = jours.length;
  const parZone = joursParZone(jours);
  return (
    <>
      <div className="mt-3 h-10 text-sm" aria-live={aLeFocus ? "polite" : "off"}>
        {lu ? (
          <>
            <b className="block truncate">{fmtDayMonth(lu.date)} : {lu.total !== null ? `${fmtNum(lu.total)} / 20` : "pas de donnée"}</b>
            <span className="sub block truncate">{lu.total !== null ? `${loadZoneOf(lu.total).label}${lu.montre ? "" : " · montre non lue"}` : ""}</span>
          </>
        ) : null}
      </div>
      <div className="mt-1" tabIndex={0} role="group" aria-label={`Charge globale jour par jour sur ${n} jours (flèches pour lire)`} style={{ height: H }}
        onPointerMove={(e) => { const r = e.currentTarget.getBoundingClientRect(); onCurseur((jours[Math.min(n - 1, Math.max(0, Math.floor(((e.clientX - r.left) / r.width) * n)))] as JourCharge).date); }}
        onPointerLeave={() => onCurseur(null)}
        onKeyDown={(e) => bougerCurseur(e, serie, curseur, onCurseur)}
        onFocus={() => setFocus(true)} onBlur={() => { setFocus(false); onCurseur(null); }}>
        <svg viewBox={`0 0 ${n} ${H}`} preserveAspectRatio="none" aria-hidden className="block h-full w-full">
          {ZONE_BOUNDS.map((b) => <line key={b} x1="0" x2={n} y1={H * (1 - b / 20)} y2={H * (1 - b / 20)} stroke="var(--c-muted)" strokeOpacity="0.35" strokeWidth="1" vectorEffect="non-scaling-stroke" />)}
          {jours.map((j, i) => {
            if (j.total === null) return null;
            const h = H * Math.min(1, Math.max(0.02, j.total / 20));
            return <rect key={j.date} x={i + 0.11} y={H - h} width={0.78} height={h} fill={j.montre ? couleur(loadZoneOf(j.total).index) : "var(--c-ink)"} fillOpacity={(j.montre ? 1 : 0.15) * (survol < 0 || survol === i ? 1 : 0.55)} />;
          })}
          {survol >= 0 ? <line x1={survol + 0.5} x2={survol + 0.5} y1="0" y2={H} stroke="var(--c-ink)" strokeWidth="1.5" vectorEffect="non-scaling-stroke" /> : null}
        </svg>
      </div>
      <div className="sub mt-1 flex justify-between"><span>{fmtDayMonth((jours[0] as JourCharge).date)}</span><span>{fmtDayMonth((jours[n - 1] as JourCharge).date)}</span></div>
      <ul className="m-0 mt-3 flex list-none flex-wrap gap-x-6 gap-y-2 p-0 text-sm">
        {[...LOAD_ZONES].reverse().map((z) => (
          <li key={z.index} className="flex items-center gap-2" title={z.meaning}>
            <i aria-hidden className="size-3.5 shrink-0 rounded-full border-2 border-line" style={{ background: couleur(z.index) }} />
            <span>{z.label}</span>
            <span className="sub whitespace-nowrap">{parZone[z.index]} jour{(parZone[z.index] as number) > 1 ? "s" : ""}</span>
          </li>
        ))}
      </ul>
    </>
  );
}
