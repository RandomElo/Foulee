// Lecture du titre Strava écrit par Eloi : portage de android/.../StravaTitle.kt (mêmes cas : fixtures/stravatitle.json).
// Priorités : la correction à la main, puis ce que la montre a mesuré. Le titre ne remplace jamais un chiffre mesuré : il remet les efforts
// mesurés dans l'ordre où ils ont été courus, et donne la séance quand ni les tours ni l'altitude ne la montrent.
// Un titre écrit par l'appli (signature à la fin de la description) n'est jamais relu.
import { dec, NBSP, roundToInt } from "./format";
import { layout, MAX_RECOVERIES_IN_TITLE, type IntervalAnalysis, type LapInfo, type RepGroup } from "./intervals";
import { APPENDED, SIGNATURE } from "./stravatext";

/** Mètres (« m »), secondes (« s ») ou tours d'un circuit (« t » : « tour », « t. »). */
export interface Qty { unit: "m" | "s" | "t"; value: number }
export interface TitleItem { reps: number; qty: Qty }
/** « 5 × (400 m + 300 m) » (`grouped`), « 4 × 600 m » ou « 2000 m ». */
export interface TitlePart { count: number; items: TitleItem[]; grouped: boolean }
export interface ParsedTitle { parts: TitlePart[]; recoveries: Qty[]; hill: boolean }

// Même rapport écrit / mesuré (à 25 % près) pour une unité : « 1 min » écrit pour des tours de 1 km reste cohérent, une autre séance non.
const TOLERANCE = 0.25;
const longOrEasy = /sortie longue|footing|endurance|(^|[^a-zà-ÿ])e?ef([^a-zà-ÿ]|$)/;
const keyword = /fraction|(^|[^a-zà-ÿ])sp[eé]([^a-zà-ÿ]|$)|vma|piste|c[oô]tes?|seuil|tempo|pyramide/;

function expand(parts: TitlePart[]): Qty[] {
  const out: Qty[] = [];
  for (const p of parts) for (let n = 0; n < p.count; n++) for (const i of p.items) for (let r = 0; r < i.reps; r++) out.push(i.qty);
  return out;
}

/** Les efforts dans l'ordre prévu. « n × a + b + c » sans parenthèses a deux lectures : n × a puis b puis c, ou n × (a + b + c). */
export function readings(p: ParsedTitle): Qty[][] {
  const literal = expand(p.parts);
  const first = p.parts[0] as TitlePart;
  const ambiguous = p.parts.length >= 2 && first.count > 1 && !first.grouped && p.parts.slice(1).every((x) => x.count === 1 && !x.grouped && x.items.every((i) => i.reps === 1));
  return ambiguous ? [literal, expand([{ count: first.count, items: p.parts.flatMap((x) => x.items), grouped: true }])] : [literal];
}

const normalize = (text: string): string => text.toLowerCase()
  .replace(/[  ]/g, " ").replace(/[’′]/g, "'").replace(/″|''/g, '"')
  // Émojis, flèches et autres symboles ne disent rien de la structure
  .replace(/[^a-z0-9à-ÿœ \n+\-/:()|×*'".,@]/g, " ")
  // Allures et mots d'intensité
  .replace(/@\s*(\d{1,2}:\d\d(\s*\/\s*km)?|\d+\s*km\b|\d+\s*k\b|[a-zà-ÿ]+)/g, " ")
  .replace(/au train|à bloc|(?<![a-zà-ÿ])(rapides?|vite)(?![a-zà-ÿ])/g, " ")
  .replace(/(\d|\))\s*[x×*]\s*(?=[\d(])/g, "$1×")
  .replace(/[ \t]+/g, " ").trim();

/** Coupe sur « - », « : » ou « | » entourés d'espaces, hors parenthèses : préfixe, séance, commentaire. */
function segmentsOf(text: string): string[] {
  const out: string[] = [];
  let depth = 0, from = 0;
  for (let i = 0; i < text.length; i++) {
    const c = text[i] as string;
    if (c === "(") depth++;
    else if (c === ")") depth--;
    else if (depth <= 0 && "-:|".includes(c) && i > 0 && i + 1 < text.length && text[i - 1] === " " && text[i + 1] === " " && !text.slice(0, i).trimEnd().endsWith(" r")) {
      out.push(text.slice(from, i).trim());
      from = i + 1;
    }
  }
  out.push(text.slice(from).trim());
  return out.filter((s) => s !== "");
}

const minutes = /^(\d+)\s*(?:minutes?|mins?|mn)(?![a-zà-ÿ])(?:\s*([0-5]?\d)(?![\d×])(?!\s*(?:m|km|min|mn|t|tours?)(?![a-zà-ÿ]))(?:\s*(?:secondes?|sec|s)(?![a-zà-ÿ]))?)?/;
const quote = /^(\d+)\s*'\s*(\d{1,2})?"?/;
const seconds = /^(\d+)\s*(?:(?:secondes?|sec|s)(?![a-zà-ÿ])|")/;
const kilometers = /^(\d+(?:[.,]\d+)?)\s*km(?![a-zà-ÿ])/;
const meters = /^(\d+)\s*m(?![a-zà-ÿ'])/;
const tours = /^(\d+)\s*(?:tours?(?![a-zà-ÿ])|t\.|t(?![a-zà-ÿ.]))/;
const times = /^(\d+)×/;

class Cursor {
  i = 0;
  constructor(readonly s: string) {}
  spaces() { while (this.s[this.i] === " ") this.i++; }
  match(r: RegExp): RegExpExecArray | null {
    this.spaces();
    const m = r.exec(this.s.slice(this.i));
    if (m) this.i += m[0].length;
    return m;
  }
  eat(c: string): boolean {
    this.spaces();
    if (this.s[this.i] !== c) return false;
    this.i++;
    return true;
  }
  /** Le contenu des parenthèses qui s'ouvrent ici, ou null. */
  parentheses(): string | null {
    this.spaces();
    if (this.s[this.i] !== "(") return null;
    let depth = 0;
    for (let j = this.i; j < this.s.length; j++) {
      if (this.s[j] === "(") depth++;
      if (this.s[j] === ")" && --depth === 0) {
        const inside = this.s.slice(this.i + 1, j);
        this.i = j + 1;
        return inside;
      }
    }
    return null;
  }
}

function quantity(c: Cursor, bare: boolean): Qty | null {
  let m = c.match(minutes) ?? c.match(quote);
  if (m) return { unit: "s", value: Number(m[1]) * 60 + Number(m[2] ?? 0) };
  if ((m = c.match(seconds))) return { unit: "s", value: Number(m[1]) };
  if ((m = c.match(kilometers))) return { unit: "m", value: Number((m[1] as string).replace(",", ".")) * 1000 };
  if ((m = c.match(meters))) return { unit: "m", value: Number(m[1]) };
  if ((m = c.match(tours))) return { unit: "t", value: Number(m[1]) };
  // « 10 × 400 » : après un nombre de fois, un nombre seul de 100 ou plus est une distance
  if (bare && (m = c.match(/^(\d{3,5})(?![\d×:.,'"])/))) return { unit: "m", value: Number(m[1]) };
  return null;
}

/** « r : 30 sec + 1 min / 200 m descente » : les quantités ; vide si illisible. */
function recoveryList(text: string): Qty[] {
  const cleaned = text.replace(/(?<![a-zà-ÿ])(trot|marche|descentes?|de récup[a-zà-ÿ]*|lent)(?![a-zà-ÿ])/g, " ").trim();
  if (cleaned === "") return [];
  const out: Qty[] = [];
  for (const piece of cleaned.split(/\+|\/| - |, |(?<![a-zà-ÿ])(?:et|ou|puis)(?![a-zà-ÿ])/)) {
    const c = new Cursor(piece.trim());
    const q = quantity(c, false);
    c.spaces();
    if (!q || c.i < c.s.length) return [];
    out.push(q);
  }
  return out;
}

const recoveryStart = /^\s*(?:r|récup[a-zà-ÿ]*|recup[a-zà-ÿ]*)(?![a-zà-ÿ])\s*:?/;

/** « ( r : … ) » ou « ( 200 m récup ) » : les quantités, vide si illisible, null si les parenthèses ne parlent pas de récupération. */
function asRecovery(inside: string): Qty[] | null {
  const m = recoveryStart.exec(inside);
  if (m) return recoveryList(inside.slice(m[0].length));
  return /récup|recup/.test(inside) ? recoveryList(inside.replace(/récup[a-zà-ÿ]*|recup[a-zà-ÿ]*/g, " ")) : null;
}

/** bloc { « + » bloc } depuis le curseur. Null quand un bloc est illisible. */
function sequence(c: Cursor, recoveries: Qty[], depth: number): TitlePart[] | null {
  const parts: TitlePart[] = [];
  for (;;) {
    let count = 1, counted = false;
    for (let m = c.match(times); m; m = c.match(times)) {
      count *= Number(m[1]);
      counted = true;
    }
    if (count < 1 || count > 60) return null;
    c.spaces();
    let part: TitlePart | null = null;
    if (c.s[c.i] === "(") {
      if (depth > 0) return null;
      let inside = c.parentheses();
      if (inside === null) return null;
      // « ( 200 m + 300 m | r : 100 m + 150 m ) »
      const bar = inside.indexOf("|");
      if (bar >= 0) {
        recoveries.push(...(asRecovery(inside.slice(bar + 1)) ?? []));
        inside = inside.slice(0, bar);
      }
      const sub = new Cursor(inside.trim());
      const inner = sequence(sub, recoveries, depth + 1);
      if (!inner) return null;
      sub.spaces();
      if (sub.i < sub.s.length) return null;
      part = { count, items: inner.flatMap((p) => p.items.map((i) => ({ reps: i.reps * p.count, qty: i.qty }))), grouped: true };
    } else {
      const q = quantity(c, counted);
      if (!q) return null;
      // « 100 m lent », « 30 sec récup » : une récupération écrite parmi les efforts ; « ef », « échauffement » : hors séance
      const role = c.match(/^(lent|trot|récup[a-zà-ÿ]*|recup[a-zà-ÿ]*)(?![a-zà-ÿ])/);
      const outside = c.match(/^(e?ef|échauffement|retour au calme)(?![a-zà-ÿ])/);
      if (role) recoveries.push(q);
      else if (!outside) part = { count, items: [{ reps: 1, qty: q }], grouped: false };
    }
    if (part) parts.push(part);
    // Récupérations entre parenthèses, ou « r 1'15 »
    for (;;) {
      const before = c.i;
      const inside = c.parentheses();
      if (inside !== null) {
        const r = asRecovery(inside);
        if (r) recoveries.push(...r);
        else if (/\d/.test(inside)) return null;
        continue;
      }
      c.i = before;
      if (c.match(/^r\s*:?\s*(?=\d)/)) {
        const q = quantity(c, false);
        if (q) recoveries.push(q);
        continue;
      }
      c.i = before;
      break;
    }
    if (!c.eat("+")) break;
    // « Échauffement + 2 x 3 km »
    c.match(/^(échauffement|retour au calme)\s*\+/);
  }
  return parts;
}

function readSegment(segment: string): { parts: TitlePart[]; recoveries: Qty[]; prefix: string } | null {
  let text = segment, prefix = "";
  // « Pyramide 1 min + 2 min » : les mots avant le premier nombre sont le préfixe
  const start = text.search(/[\d(]/);
  if (start < 0) return null;
  if (start > 0) {
    prefix = text.slice(0, start);
    text = text.slice(start);
    if (!/^\s*(échauffement|retour au calme)\s*\+\s*$/.test(prefix) && !keyword.test(prefix) && !longOrEasy.test(prefix)) return null;
  }
  const c = new Cursor(text);
  const recoveries: Qty[] = [];
  const parts = sequence(c, recoveries, 0);
  if (!parts) return null;
  c.spaces();
  const rest = c.s.slice(c.i).trim();
  // Des mots peuvent suivre, jamais la suite d'une structure
  if (parts.length === 0 || /\d/.test(rest) || rest.startsWith("+") || rest.startsWith("×")) return null;
  return { parts, recoveries, prefix };
}

/** Null quand le titre est celui de l'appli, n'est pas une séance, ou ne se lit pas en entier. */
export function parseStravaTitle(name: string, description: string, labels: string[] = []): ParsedTitle | null {
  if (description.trim().endsWith(SIGNATURE) && !description.includes(APPENDED)) return null;
  if (labels.some((l) => l.toLowerCase() === "longrun")) return null;
  const segments = segmentsOf(normalize(name));
  for (let index = 0; index < segments.length; index++) {
    const segment = segments[index] as string;
    const read = readSegment(segment);
    if (!read) continue;
    const prefix = `${segments.slice(0, index).join(" ")} ${read.prefix}`;
    // Une sortie longue ou un footing le restent, quels que soient leurs blocs
    if (longOrEasy.test(prefix) || longOrEasy.test(segment)) return null;
    // Une seule quantité n'est pas une structure (« Spé 5 km » n'est que le préfixe) : on cherche plus loin
    if (!read.parts.some((p) => p.count > 1) && read.parts.reduce((n, p) => n + p.items.length, 0) < 2) continue;
    let recoveries = read.recoveries;
    if (recoveries.length === 0) {
      for (const line of description.split("\n")) {
        const m = /^\s*(?:r|récup[a-zà-ÿ]*|recup[a-zà-ÿ]*)\s*:\s*(.+)$/.exec(normalize(line));
        if (m) {
          recoveries = recoveryList(m[1] as string);
          break;
        }
      }
    }
    return { parts: read.parts, recoveries, hill: /c[oô]tes?/.test(prefix) };
  }
  return null;
}

function label(q: Qty): string {
  if (q.unit === "m") return q.value >= 3000 ? `${dec(q.value / 1000, 1)}${NBSP}km` : `${roundToInt(q.value)}${NBSP}m`;
  if (q.unit === "t") return `${roundToInt(q.value)}${NBSP}t.`;
  const s = roundToInt(q.value), m = Math.floor(s / 60), r = s % 60;
  if (m === 0) return `${r}${NBSP}s`;
  return r !== 0 ? `${m}${NBSP}min${NBSP}${String(r).padStart(2, "0")}` : `${m}${NBSP}min`;
}

function recoveriesText(labels: string[]): string {
  const shown = new Set(labels).size === 1 ? [labels[0] as string] : labels;
  return shown.length > 0 && shown.length < MAX_RECOVERIES_IN_TITLE ? ` (r${NBSP}: ${shown.join(" + ")})` : "";
}

/** Le titre d'une séance connue seulement par ce qu'Eloi a écrit. */
export function renderStravaTitle(p: ParsedTitle): string {
  const only = p.parts.length === 1 ? (p.parts[0] as TitlePart) : null;
  if (only && p.hill && !only.grouped && only.items[0]?.qty.unit === "m") return `${only.count}${NBSP}× côte de ${label(only.items[0].qty)}`;
  const item = (i: TitleItem) => (i.reps > 1 ? `${i.reps} × ` : "") + label(i.qty);
  const times = (n: number) => (n > 1 ? `${n} × ` : "");
  const efforts = p.parts.map((part) => (part.grouped && (part.items.length > 1 || (part.items[0] as TitleItem).reps > 1)
    ? `${times(part.count)}(${part.items.map(item).join(" + ")})`
    : times(part.count) + item(part.items[0] as TitleItem))).join(" + ");
  return efforts + recoveriesText(p.recoveries.map(label));
}

/**
 * Les efforts mesurés dans l'ordre où ils ont été courus, quand le titre les annonce dans cet ordre : même nombre d'efforts, une seule valeur
 * écrite par type, et un rapport écrit / mesuré constant par unité. Tous les chiffres viennent des tours.
 * Null quand le titre des tours le dit déjà ainsi, ou quand le titre Strava ne correspond pas.
 */
export function reorderByStravaTitle(a: IntervalAnalysis, p: ParsedTitle): string | null {
  const work: LapInfo[] = a.laps.filter((l) => l.role === "WORK");
  if (work.some((l) => l.group === null)) return null;
  const groups = work.map((l) => l.group as number);
  const runsOf = (part: number[]): [number, number][] => {
    const out: [number, number][] = [];
    for (const g of part) {
      const last = out[out.length - 1];
      if (last && last[0] === g) last[1]++;
      else out.push([g, 1]);
    }
    return out;
  };
  const runs = runsOf(groups);
  // Chaque type déjà d'un seul tenant, ou un bloc répété déjà écrit tel que couru
  if (runs.length === new Set(groups).size || layout(a).block) return null;
  const key = (q: Qty) => `${q.unit}${q.value}`;
  const matches = readings(p).some((reading) => {
    // Un titre avec une seule sorte d'effort ne dit rien de leur ordre
    if (reading.length !== work.length || new Set(reading.map(key)).size < 2) return false;
    const written = new Map<number, string>();
    for (let i = 0; i < groups.length; i++) {
      const g = groups[i] as number, k = key(reading[i] as Qty);
      if (written.has(g) && written.get(g) !== k) return false;
      written.set(g, k);
    }
    return (["m", "s", "t"] as const).every((unit) => {
      const ratios = reading.flatMap((q, i) => (q.unit === unit ? [((unit === "s" ? work[i]?.lap.duration : work[i]?.lap.distance) as number) / q.value] : []));
      if (ratios.length === 0) return true;
      const sorted = [...ratios].sort((x, y) => x - y);
      const mid = Math.floor(sorted.length / 2);
      const median = sorted.length % 2 === 1 ? (sorted[mid] as number) : ((sorted[mid - 1] as number) + (sorted[mid] as number)) / 2;
      return median > 0 && ratios.every((r) => Math.abs(r - median) / median <= TOLERANCE);
    });
  });
  if (!matches) return null;
  const group = (g: number) => a.groups[g] as RepGroup;
  const written = (part: number[]) => runsOf(part).map(([g, n]) => (n > 1 ? `${n} × ` : "") + group(g).label).join(" + ");
  // Toute la séance deux fois (1 + 2 + 3 + 2 + 1 min, deux fois) : écrite en bloc
  let length = 0;
  for (let len = 2; len <= Math.floor(groups.length / 2) && length === 0; len++) {
    if (groups.length % len === 0 && groups.every((g, i) => g === groups[i % len])) length = len;
  }
  const efforts = length > 0 ? `${groups.length / length} × (${written(groups.slice(0, length))})` : written(groups);
  const recoveries = runs.map(([g]) => group(g).recovery?.label).filter((r): r is string => r !== undefined);
  return efforts + recoveriesText([...new Set(recoveries)]);
}

/** Le titre d'une course : les tours (dans l'ordre du titre Strava quand il concorde), sinon les côtes de l'altitude, sinon le titre Strava. */
export function resolveTitle(laps: IntervalAnalysis | null, hills: string | null, parsed: ParsedTitle | null): string | null {
  if (laps) return (parsed ? reorderByStravaTitle(laps, parsed) : null) ?? laps.title;
  if (hills !== null) return hills;
  return parsed ? renderStravaTitle(parsed) : null;
}
