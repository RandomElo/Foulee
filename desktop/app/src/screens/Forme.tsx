import { useCallback, useMemo, useState } from "react";
import { donneesMontre, formatPoint, healthSummary, hours, indexDeDate, progression, type HealthMetric, type MesureMontre } from "@foulee/core";
import { Squelette } from "../components/Squelette";
import { useData } from "../DataProvider";
import { BarresCharge } from "../components/BarresCharge";
import { CarteCourbe, valeurLue } from "../components/CarteCourbe";
import { bougerCurseur, Courbe, type Serie } from "../components/Courbe";
import { Depliable } from "../components/Depliable";
import { Modal } from "../components/Modal";
import { Empty } from "../components/ui";
import { fmtDayMonth, fmtNum } from "../lib/format";

const PERIODES = [[7, "7 j"], [30, "30 j"], [90, "3 mois"], [365, "1 an"]] as const;
const PERIODES_CHARGE = [[30, "1 mois"], [90, "3 mois"], [180, "6 mois"]] as const;
const COULEUR: Record<HealthMetric["status"], string> = { good: "var(--c-mint)", normal: "var(--c-yellow)", low: "var(--c-pink)" };

type Survol = { curseur: string | null; onCurseur: (d: string | null) => void };

function Periodes({ choix, options, onPick, label }: { choix: number; options: readonly (readonly [number, string])[]; onPick: (v: number) => void; label: string }) {
  return (
    <div className="flex flex-wrap gap-1.5" role="group" aria-label={label}>
      {options.map(([v, t]) => <button key={v} className={`btn btn-small ${choix === v ? "btn-main" : ""}`} aria-pressed={choix === v} onClick={() => onPick(v)}>{t}</button>)}
    </div>
  );
}

/** Les indicateurs se partagent leur rangée à parts égales et la remplissent : une seule rangée en grand écran, sinon trois puis deux (grille de six). */
function largeur(i: number, n: number): string {
  const parRangee = n === 4 ? 2 : n < 3 ? n : i < n - (n % 3) ? 3 : n % 3;
  return ["", "min-[640px]:col-span-6", "min-[640px]:col-span-3", "min-[640px]:col-span-2"][parRangee] ?? "";
}

function Indicateur({ m, className, onOpen, curseur, onCurseur }: { m: HealthMetric; className: string; onOpen: () => void } & Survol) {
  const lu = m.series[indexDeDate(m.series, curseur)];
  return (
    <button className={`card flex flex-col text-left min-[1100px]:flex-1 min-[1100px]:basis-0 ${className}`} onClick={onOpen} aria-label={`${m.label} : ${m.value} ${m.unit ?? ""}, ${m.statusLabel}. Voir le détail`}
      onKeyDown={(e) => bougerCurseur(e, m.series, curseur, onCurseur)} onBlur={() => onCurseur(null)}>
      <div className="flex w-full flex-wrap items-start justify-between gap-2">
        <h2 className="title">{m.label}</h2>
        <span className="pill" style={{ background: COULEUR[m.status] }}>{m.statusLabel}</span>
      </div>
      {/* Au survol, la ligne de la valeur dit le jour lu et sa valeur : rien ne s'ajoute ni ne bouge. */}
      <div className="mt-2 flex flex-wrap items-baseline gap-x-2">
        {lu ? <>
          <b className="whitespace-nowrap text-3xl font-black tabular-nums">{lu[1] === null ? "–" : formatPoint(m.key, lu[1])}</b>
          <span className="sub">{fmtDayMonth(lu[0])}</span>
        </> : <>
          <b className="whitespace-nowrap text-3xl font-black">{m.value}</b>
          {m.unit ? <span className="sub">{m.unit}</span> : null}
        </>}
      </div>
      <div className="mt-auto w-full pt-2"><Courbe serie={m.series} band={m.band} inverted={m.inverted} titre={`Tendance : ${m.label}`} curseur={curseur} onCurseur={onCurseur} /></div>
    </button>
  );
}

/** La courbe agrandie de la fenêtre de détail : son survol est à elle seule. */
function CourbeDetail({ m }: { m: HealthMetric }) {
  const [curseur, setCurseur] = useState<string | null>(null);
  return <Courbe serie={m.series} band={m.band} inverted={m.inverted} hauteur={120} titre={`Tendance : ${m.label}`} curseur={curseur} onCurseur={setCurseur} format={(v) => formatPoint(m.key, v)} clavier bornes />;
}

function Progression({ curseur, onCurseur }: Survol) {
  const { analysis, today } = useData();
  const [jours, setJours] = useState(90);
  const valeurs = useMemo(() => progression(analysis, today, jours), [analysis, today, jours]);
  return (
    <section className="card" aria-labelledby="h-progression">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="title" id="h-progression">Ma progression</h2>
        <Periodes choix={jours} options={PERIODES_CHARGE} onPick={setJours} label="Période de la progression" />
      </div>
      <BarresCharge jours={valeurs} curseur={curseur} onCurseur={onCurseur} />
    </section>
  );
}

function CartesCharge({ curseur, onCurseur }: Survol) {
  const { analysis, today } = useData();
  const globale = useMemo(() => progression(analysis, today, 28).map((j): [string, number | null] => [j.date, j.total]), [analysis, today]);
  const fatigue = useMemo(() => analysis.load.slice(-90).map((p): [string, number | null] => [p.date, p.fatigue]), [analysis]);
  const cartes = [
    { titre: "Charge globale · 28 j", serie: globale, max: 20 },
    { titre: "Fatigue · 3 mois", serie: fatigue, max: 10 },
  ];
  return (
    <div className="grid grid-cols-[minmax(0,1fr)] items-stretch gap-4 min-[900px]:grid-cols-[repeat(2,minmax(0,1fr))]">
      {cartes.map((c) => (
        <CarteCourbe key={c.max} className="card" titre={c.titre} aide={`Sur ${c.max}`} serie={c.serie} domaine={[0, c.max]} hauteur={100}
          format={(v) => fmtNum(v)} formatSurvol={(v) => `${fmtNum(v)} / ${c.max}`} curseur={curseur} onCurseur={onCurseur} />
      ))}
    </div>
  );
}

const entier = (v: number) => Math.round(v).toLocaleString("fr-FR");
const MONTRE: { cle: MesureMontre; titre: string; format: (v: number) => string }[] = [
  { cle: "sommeil", titre: "Sommeil", format: (v) => hours(v * 3600) },
  { cle: "fcRepos", titre: "FC au repos", format: (v) => `${entier(v)} bpm` },
  { cle: "vfc", titre: "VFC nocturne", format: (v) => `${entier(v)} ms` },
  { cle: "pas", titre: "Pas", format: (v) => `${entier(v)} pas` },
  { cle: "bodyBattery", titre: "Body Battery max", format: (v) => `${entier(v)}/100` },
];

function DonneesMontre({ jours, curseur, onCurseur }: { jours: number } & Survol) {
  const { data, today } = useData();
  const { pas, series } = useMemo(() => donneesMontre(data.daily, today, jours), [data.daily, today, jours]);
  const [ouvert, setOuvert] = useState<MesureMontre | null>(null);
  const fermer = useCallback(() => setOuvert(null), []);
  const scores = new Map(series.scoreSommeil);
  const avecScore = (c: (typeof MONTRE)[number]) => (v: number, date: string) => {
    const score = c.cle === "sommeil" ? scores.get(date) ?? null : null;
    return `${c.format(v)}${score !== null ? ` · score ${entier(score)}` : ""}`;
  };
  const detail = MONTRE.find((c) => c.cle === ouvert);
  return (
    <>
      <Depliable titre="Données de la montre">
        {pas > 1 ? <p className="sub mb-0 mt-2">Moyennes par semaine.</p> : null}
        <div className="mt-3 grid grid-cols-[minmax(0,1fr)] gap-3 min-[640px]:grid-cols-[repeat(2,minmax(0,1fr))] min-[1100px]:grid-cols-[repeat(3,minmax(0,1fr))]">
          {MONTRE.map((c) => (
            <CarteCourbe key={c.cle} className="border-2 border-track p-2.5" style={{ borderRadius: "calc(var(--radius) - 4px)" }} titre={c.titre} serie={series[c.cle]} pas={pas} hauteur={40}
              format={c.format} curseur={curseur} onCurseur={onCurseur} onOpen={() => { onCurseur(null); setOuvert(c.cle); }} />
          ))}
        </div>
      </Depliable>
      {detail ? (
        <Modal title={detail.titre} subtitle={valeurLue(series[detail.cle], null, pas, avecScore(detail))} onClose={fermer}>
          {pas > 1 ? <p className="sub mb-0 mt-2">Moyennes par semaine.</p> : null}
          <div className="mt-2"><CourbeMontre serie={series[detail.cle]} pas={pas} titre={detail.titre} format={avecScore(detail)} /></div>
        </Modal>
      ) : null}
    </>
  );
}

/** La courbe de la montre agrandie dans la fenêtre de détail, avec son propre survol. */
function CourbeMontre({ serie, pas, titre, format }: { serie: Serie; pas: number; titre: string; format: (v: number, date: string) => string }) {
  const [curseur, setCurseur] = useState<string | null>(null);
  return <Courbe serie={serie} pas={pas} hauteur={120} titre={titre} curseur={curseur} onCurseur={setCurseur} format={format} clavier bornes />;
}

/** Santé et charge : les indicateurs, la progression et les courbes de charge, puis les données brutes repliées. Le jour survolé est le même partout. */
export function Forme() {
  const { data, analysis, today, loading } = useData();
  const [jours, setJours] = useState<number>(30);
  const [ouvert, setOuvert] = useState<HealthMetric["key"] | null>(null);
  const [curseur, onCurseur] = useState<string | null>(null);
  const fermer = useCallback(() => setOuvert(null), []);
  // « Condition » n'est pas affichée, par choix, comme sur le téléphone.
  const metriques = useMemo(() => healthSummary(jours, data.seances, data.daily, analysis, today).filter((x) => x.key !== "fitness"), [jours, data, analysis, today]);
  if (loading) return <Squelette />;
  const m = metriques.find((x) => x.key === ouvert) ?? null;
  const survol = { curseur, onCurseur };
  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="title text-2xl">Forme</h1>
        <Periodes choix={jours} options={PERIODES} onPick={setJours} label="Période" />
      </div>
      {data.seances.length === 0 && data.daily.length === 0 ? (
        <div className="mt-4"><Empty>Pas encore de données de ta montre : connecte Garmin dans Profil, la lecture remplit cet écran.</Empty></div>
      ) : (
        <div className="mt-4 grid grid-cols-[minmax(0,1fr)] gap-4">
          {metriques.length > 0 ? (
            <div className="grid grid-cols-1 items-stretch gap-4 min-[640px]:grid-cols-6 min-[1100px]:flex">
              {metriques.map((x, i) => <Indicateur key={x.key} m={x} className={largeur(i, metriques.length)} onOpen={() => { onCurseur(null); setOuvert(x.key); }} {...survol} />)}
            </div>
          ) : null}
          <Progression {...survol} />
          <CartesCharge {...survol} />
          <DonneesMontre jours={jours} {...survol} />
        </div>
      )}
      {m ? (
        <Modal title={m.label} subtitle={`${m.value} ${m.unit ?? ""} · ${m.statusLabel}`} onClose={fermer}>
          <div className="mt-2"><CourbeDetail m={m} /></div>
          {m.delta ? <p className="mb-0 mt-3 font-bold">{m.delta}</p> : null}
          <p className="mb-0 mt-2">{m.sentence}</p>
        </Modal>
      ) : null}
    </>
  );
}
