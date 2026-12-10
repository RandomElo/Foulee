import { useState, type KeyboardEvent } from "react";
import { indexDeDate } from "@foulee/core";
import { fmtDayMonth } from "../lib/format";

export type Serie = [string, number | null][];

/** Flèches, Début et Fin déplacent le jour lu : le survol au clavier. */
export function bougerCurseur(e: KeyboardEvent, serie: Serie, curseur: string | null, onCurseur: (d: string | null) => void, pas = 1) {
  if (!["ArrowLeft", "ArrowRight", "Home", "End"].includes(e.key) || serie.length === 0) return;
  e.preventDefault();
  const i = indexDeDate(serie, curseur, pas);
  const dernier = serie.length - 1;
  const j = e.key === "Home" ? 0 : e.key === "End" ? dernier : i < 0 ? dernier : Math.min(dernier, Math.max(0, i + (e.key === "ArrowLeft" ? -1 : 1)));
  onCurseur((serie[j] as Serie[number])[0]);
}

interface Props {
  serie: Serie;
  titre: string;
  /** Plage normale. */
  band?: [number, number];
  /** Axe retourné (allure : plus bas = mieux). */
  inverted?: boolean;
  /** Hauteur du tracé en pixels. */
  hauteur?: number;
  /** Axe fixe ; sinon du minimum au maximum de la série. */
  domaine?: [number, number];
  /** Jours couverts par un point (7 : moyenne par semaine). */
  pas?: number;
  /** Le jour survolé, partagé entre les courbes d'un écran. */
  curseur?: string | null;
  onCurseur?: (date: string | null) => void;
  /** Dit la valeur du jour survolé ; sans lui, pas de ligne de lecture. */
  format?: (v: number, date: string) => string;
  /** La courbe reçoit elle-même le focus (inutile quand elle est déjà dans un bouton). */
  clavier?: boolean;
  /** Première et dernière date sous le tracé. */
  bornes?: boolean;
}

const W = 300;

/** Une courbe simple sans axes : dernier point marqué, jour survolé lu au-dessus (ligne à hauteur réservée : rien ne bouge). */
export function Courbe({ serie, titre, band, inverted = false, hauteur = 56, domaine, pas = 1, curseur = null, onCurseur, format, clavier = false, bornes = false }: Props) {
  const [aLeFocus, setFocus] = useState(false);
  const valeurs = serie.map((p) => p[1]).filter((v): v is number => v !== null);
  const lecture = indexDeDate(serie, curseur, pas);
  const point = lecture >= 0 ? serie[lecture] : undefined;
  // Sans `format`, le jour survolé est marqué sur le tracé et sa valeur se lit ailleurs (à côté du titre).
  const ligne = format ? (
    <div className="h-5 truncate text-sm font-bold" aria-live={aLeFocus ? "polite" : "off"}>
      {point ? `${pas > 1 ? "Sem. du " : ""}${fmtDayMonth(point[0])} : ${point[1] === null ? "pas de donnée" : format(point[1], point[0])}` : ""}
    </div>
  ) : null;
  const pied = bornes && serie.length > 1 ? <div className="sub mt-1 flex justify-between"><span>{fmtDayMonth((serie[0] as Serie[number])[0])}</span><span>{fmtDayMonth((serie[serie.length - 1] as Serie[number])[0])}</span></div> : null;
  if (valeurs.length < 2) return <>{ligne}<div className="sub" style={{ height: hauteur }} role="img" aria-label={titre}>Pas encore assez de points</div>{pied}</>;

  const bas = domaine?.[0] ?? Math.min(...valeurs);
  const haut = domaine?.[1] ?? Math.max(...valeurs);
  const ecart = haut - bas || 1;
  const x = (i: number) => 6 + (serie.length === 1 ? (W - 12) / 2 : (i / (serie.length - 1)) * (W - 12));
  const y = (v: number) => { const t = (v - bas) / ecart; return 4 + (inverted ? t : 1 - t) * (hauteur - 8); };
  let d = "";
  let enCours = false;
  serie.forEach(([, v], i) => {
    if (v === null) { enCours = false; return; }
    d += `${enCours ? "L" : "M"}${x(i).toFixed(1)} ${y(v).toFixed(1)} `;
    enCours = true;
  });
  const dernier = [...serie.keys()].reverse().find((i) => serie[i]?.[1] !== null) as number;
  const [yb, yh] = band ? ([y(band[1]), y(band[0])].sort((a, b) => a - b) as [number, number]).map((v) => Math.min(hauteur, Math.max(0, v))) as [number, number] : [0, 0];
  // Les points sont posés par-dessus le dessin : étiré en largeur, il les écraserait.
  const marque = (i: number, v: number, couleur: string) => (
    <span aria-hidden className="pointer-events-none absolute size-2.5 -translate-x-1/2 -translate-y-1/2 rounded-full border-2" style={{ left: `${(x(i) / W) * 100}%`, top: y(v), background: couleur, borderColor: "var(--c-ink)" }} />
  );
  const survoler = (clientX: number, cadre: DOMRect) => {
    if (!onCurseur || cadre.width === 0) return;
    const i = Math.round(((((clientX - cadre.left) / cadre.width) * W - 6) / (W - 12)) * (serie.length - 1));
    onCurseur((serie[Math.min(serie.length - 1, Math.max(0, i))] as Serie[number])[0]);
  };
  const focusable = clavier && onCurseur;
  return (
    <>
      {ligne}
      <div className="relative" style={{ height: hauteur }}
        onPointerMove={onCurseur ? (e) => survoler(e.clientX, e.currentTarget.getBoundingClientRect()) : undefined}
        onPointerLeave={onCurseur ? () => onCurseur(null) : undefined}
        {...(focusable ? {
          tabIndex: 0, role: "group", "aria-label": `${titre} (flèches pour lire jour par jour)`,
          onKeyDown: (e: KeyboardEvent) => bougerCurseur(e, serie, curseur, onCurseur, pas),
          onFocus: () => setFocus(true), onBlur: () => { setFocus(false); onCurseur(null); },
        } : {})}>
        <svg viewBox={`0 0 ${W} ${hauteur}`} preserveAspectRatio="none" role="img" aria-label={titre} className="block h-full w-full">
          {band && yh - yb > 1 && yh - yb < hauteur * 0.7 ? <rect x="0" y={yb} width={W} height={Math.max(yh - yb, 1)} fill="var(--c-band)" fillOpacity="0.3" /> : null}
          <path d={d} fill="none" stroke="var(--c-ink)" strokeWidth="2.5" strokeLinejoin="round" strokeLinecap="round" vectorEffect="non-scaling-stroke" />
          {point ? <line x1={x(lecture)} x2={x(lecture)} y1="0" y2={hauteur} stroke="var(--c-muted)" strokeWidth="1.5" vectorEffect="non-scaling-stroke" /> : null}
        </svg>
        {marque(dernier, serie[dernier]?.[1] as number, "var(--c-yellow)")}
        {point && point[1] !== null ? marque(lecture, point[1], "var(--c-accent)") : null}
      </div>
      {pied}
    </>
  );
}
