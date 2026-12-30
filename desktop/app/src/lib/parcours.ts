import type { Point } from "../ipc/garmin";

/** Le parcours dans un carré de `cote`, proportions gardées (la longitude est resserrée selon la latitude), nord en haut. null : rien à dessiner. */
export function tracer(points: Point[], cote = 100, marge = 6): [number, number][] | null {
  if (points.length < 2) return null;
  const k = Math.cos((points[0][0] * Math.PI) / 180);
  const xs = points.map(([, lon]) => lon * k);
  const ys = points.map(([lat]) => -lat);
  const [x0, x1, y0, y1] = [Math.min(...xs), Math.max(...xs), Math.min(...ys), Math.max(...ys)];
  const etendue = Math.max(x1 - x0, y1 - y0);
  if (!(etendue > 0)) return null;
  const echelle = (cote - 2 * marge) / etendue;
  const centre = (v: number, min: number, max: number) => Math.round((cote / 2 + (v - (min + max) / 2) * echelle) * 100) / 100;
  return points.map((_, i) => [centre(xs[i], x0, x1), centre(ys[i], y0, y1)]);
}
