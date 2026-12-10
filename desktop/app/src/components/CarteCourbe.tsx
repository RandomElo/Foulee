import { useState, type CSSProperties } from "react";
import { indexDeDate } from "@foulee/core";
import { bougerCurseur, Courbe, type Serie } from "./Courbe";
import { fmtDayMonth } from "../lib/format";

type Format = (v: number, date: string) => string;

/** La valeur à écrire à côté du titre : le jour survolé s'il est dans la série, sinon la dernière valeur connue. */
export function valeurLue(serie: Serie, curseur: string | null, pas: number, format: Format, formatSurvol: Format = format): string {
  const point = serie[indexDeDate(serie, curseur, pas)];
  if (point) return `${fmtDayMonth(point[0])} : ${point[1] === null ? "pas de donnée" : formatSurvol(point[1], point[0])}`;
  const dernier = [...serie].reverse().find((p) => p[1] !== null);
  return dernier ? format(dernier[1] as number, dernier[0]) : "–";
}

interface Props {
  titre: string;
  serie: Serie;
  format: Format;
  /** Valeur du jour survolé, si elle en dit plus que la dernière (le maximum de l'échelle). */
  formatSurvol?: Format;
  curseur: string | null;
  onCurseur: (d: string | null) => void;
  pas?: number;
  hauteur: number;
  domaine?: [number, number];
  /** Avec lui, toute la carte est un bouton qui ouvre le détail. */
  onOpen?: () => void;
  className?: string;
  style?: CSSProperties;
  aide?: string;
}

/** Une courbe dont le titre et la valeur tiennent sur une seule ligne. */
export function CarteCourbe({ titre, serie, format, formatSurvol, curseur, onCurseur, pas = 1, hauteur, domaine, onOpen, className = "", style, aide }: Props) {
  const [aLeFocus, setFocus] = useState(false);
  const valeur = valeurLue(serie, curseur, pas, format, formatSurvol);
  const contenu = (
    <>
      <span className="mb-2 flex w-full items-baseline justify-between gap-2" title={aide}>
        <span role="heading" aria-level={onOpen ? 3 : 2} className="title min-w-0 truncate">{titre}</span>
        <b className="whitespace-nowrap text-sm tabular-nums" aria-live={aLeFocus ? "polite" : "off"}>{valeur}</b>
      </span>
      <span className="block w-full">
        <Courbe serie={serie} pas={pas} hauteur={hauteur} domaine={domaine} titre={titre} curseur={curseur} onCurseur={onCurseur} clavier={!onOpen} bornes={!onOpen} />
      </span>
    </>
  );
  const focus = { onFocus: () => setFocus(true), onBlur: () => { setFocus(false); onCurseur(null); } };
  return onOpen ? (
    <button className={`block w-full min-w-0 text-left ${className}`} style={style} onClick={onOpen} aria-label={`${titre} : ${valeur}. Voir le détail`}
      onKeyDown={(e) => bougerCurseur(e, serie, curseur, onCurseur, pas)} {...focus}>{contenu}</button>
  ) : (
    <section className={className} style={style} aria-label={titre} {...focus}>{contenu}</section>
  );
}
