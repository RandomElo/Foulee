/** Espace insécable : celle des titres et des textes générés (U+00A0), comme côté Android. */
export const NBSP = " ";

/**
 * Équivalent de `Insights.dec` du Kotlin : DecimalFormat « 0.## » en locale française (virgule),
 * arrondi à la moitié paire (comportement par défaut de DecimalFormat), zéros de fin supprimés.
 */
export function dec(value: number, digits = 1): string {
  // Comme DecimalFormat côté Kotlin (toFixed donnerait « NaN » ou « Infinity », que BigInt refuse).
  if (!Number.isFinite(value)) return Number.isNaN(value) ? "NaN" : value > 0 ? "∞" : "-∞";
  // Sur la valeur binaire exacte (multiplier avant d'arrondir la perdrait : 7,35 vaut 7,3499…).
  const [whole, decimals = ""] = Math.abs(value).toFixed(60).split(".") as [string, string?];
  const kept = BigInt(whole + decimals.slice(0, digits));
  const rest = decimals.slice(digits);
  const half = "5".padEnd(rest.length, "0");
  const n = rest > half || (rest === half && kept % 2n === 1n) ? kept + 1n : kept;
  const text = n.toString().padStart(digits + 1, "0");
  const fraction = text.slice(text.length - digits).replace(/0+$/, "");
  const sign = value < 0 && n !== 0n ? "-" : "";
  return sign + text.slice(0, text.length - digits) + (digits > 0 && fraction ? "," + fraction : "");
}

/** `roundToInt()` de Kotlin = `Math.round` de Java : moitié vers le haut. */
export const roundToInt = (x: number): number => Math.round(x);
