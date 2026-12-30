import { LoaderCircle } from "lucide-react";
import type { Point } from "../ipc/garmin";
import { tracer } from "../lib/parcours";
import { DELAI_MAX, useParcours } from "../lib/useParcours";
import { duree } from "../synchro";

/**
 * Le dessin du parcours, sans fond de carte : départ en vert, arrivée en rouge (comme sur le téléphone).
 * La boîte est toujours là, à la même taille : rien ne bouge quand le tracé arrive.
 */
export function Parcours({ points, enAttente, grand = false }: { points: Point[] | undefined; enAttente: boolean; grand?: boolean }) {
  const boite = `${grand ? "h-56 w-full" : "size-28"} shrink-0 rounded-[10px] bg-track`;
  const p = points ? tracer(points) : null;
  if (!p) {
    const vide = `${boite} grid place-items-center`;
    if (!points && enAttente) return <div className={vide} role="status" aria-label="Lecture du tracé"><LoaderCircle size={22} aria-hidden className="animate-spin text-muted motion-reduce:animate-none" /></div>;
    return <div className={vide}><span className="sub whitespace-nowrap">{points ? "Pas de tracé" : "Pas lu"}</span></div>;
  }
  const bout = ([x, y]: [number, number], couleur: string) => <circle cx={x} cy={y} r={grand ? 2.2 : 4} fill={couleur} stroke="var(--c-card)" strokeWidth={grand ? 0.8 : 1.5} />;
  return (
    <svg viewBox="0 0 100 100" role="img" aria-label="Dessin du parcours" className={boite}>
      <polyline points={p.map((xy) => xy.join(",")).join(" ")} fill="none" stroke="var(--c-accent)" strokeWidth={2.5} strokeLinecap="round" strokeLinejoin="round" vectorEffect="non-scaling-stroke" />
      {bout(p[0], "var(--c-good)")}
      {bout(p[p.length - 1], "var(--c-bad)")}
    </svg>
  );
}

/** La lecture en cours (ce qu'on attend, depuis quand, le délai maximum, « Passer ») ou son échec, sur une seule ligne de hauteur fixe. */
export function EtatParcours({ traces, quoi, className = "" }: { traces: ReturnType<typeof useParcours>; quoi: (restants: number) => string; className?: string }) {
  return (
    <div className={`flex h-9 min-w-0 items-center gap-3 ${className}`}>
      {traces.attente ? (
        <>
          <span className="sub truncate tabular-nums" role="status">{quoi(traces.attente.restants)} · {duree(traces.attente.depuis)} / {DELAI_MAX / 60_000} min</span>
          <button className="btn btn-small" onClick={traces.passer}>Passer</button>
        </>
      ) : traces.erreur ? <p role="alert" className="m-0 truncate font-bold text-bad" title={traces.erreur}>Parcours : {traces.erreur}</p> : null}
    </div>
  );
}

/** La carte « Parcours » d'une séance. À monter avec `key={id}` : changer de séance repart d'une lecture neuve. */
export function CarteParcours({ id }: { id: number }) {
  const traces = useParcours([id]);
  return (
    <section className="card" aria-label="Parcours">
      <div className="mb-2 flex items-center justify-between gap-3">
        <h2 className="title">Parcours</h2>
        <EtatParcours traces={traces} quoi={() => "Garmin"} className="justify-end" />
      </div>
      <Parcours points={traces.parcours.get(id)} enAttente={traces.enAttente} grand />
    </section>
  );
}
