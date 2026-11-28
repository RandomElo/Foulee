import type { Point } from "../garmin";
import { tracer } from "../lib/parcours";

/** Le dessin du parcours, sans fond de carte : départ en vert, arrivée en rouge (comme sur le téléphone). Rien sans GPS. */
export function Parcours({ points }: { points: Point[] | undefined }) {
  const p = points ? tracer(points) : null;
  if (!p) return null;
  const bout = ([x, y]: [number, number], couleur: string) => <circle cx={x} cy={y} r={4} fill={couleur} stroke="var(--c-card)" strokeWidth={1.5} />;
  return (
    <svg viewBox="0 0 100 100" role="img" aria-label="Dessin du parcours" className="size-28 shrink-0 rounded-[10px] bg-track">
      <polyline points={p.map((xy) => xy.join(",")).join(" ")} fill="none" stroke="var(--c-accent)" strokeWidth={2.5} strokeLinecap="round" strokeLinejoin="round" vectorEffect="non-scaling-stroke" />
      {bout(p[0], "var(--c-good)")}
      {bout(p[p.length - 1], "var(--c-bad)")}
    </svg>
  );
}
