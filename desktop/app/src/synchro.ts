// L'orchestrateur des lectures (Garmin, Nolio, Strava), sans React : au lancement en fond, et pour les boutons de Profil.
// Chaque source dit ce qu'on attend et depuis quand, a un délai maximum, et peut être passée. Jamais deux lectures de la même source.
import { garmin, rattrapageGarmin, resumeBilanGarmin } from "./ipc/garmin";
import { nolio, resumeBilan } from "./ipc/nolio";
import { resumeBilanStrava, strava } from "./ipc/strava";
import { texteErreur } from "./lib/format";

export const SOURCES = ["garmin", "nolio", "strava"] as const;
export type SourceId = (typeof SOURCES)[number];
export const NOM_SOURCE: Record<SourceId, string> = { garmin: "Garmin", nolio: "Nolio", strava: "Strava" };

export interface Progres { etape: string; fait: number; total: number }
/** `complet` : tout l'historique ; `longue` : une lecture complète, qui a droit à plus de temps. */
export interface Lecture { complet: boolean; longue?: boolean }

export interface Source {
  /** La lecture à lancer toute seule à l'ouverture, ou null (jamais connectée, jamais lue). */
  auto(): Promise<Lecture | null>;
  /** Rend le bilan en une phrase. */
  lire(complet: boolean, progres: (p: Progres) => void): Promise<string>;
  annuler(): Promise<void>;
  /** Nolio et Strava partagent le navigateur piloté : l'une après l'autre. */
  navigateur?: boolean;
}

export type Phase = "repos" | "attente" | "lecture" | "ok" | "echec" | "passee";
export interface EtatSource extends Progres {
  phase: Phase;
  /** Début de l'attente ou de la lecture, puis fin (ms). */
  depuis: number;
  fin: number;
  message: string;
}
export type Etats = Record<SourceId, EtatSource>;

export const enCoursDe = (e: EtatSource): boolean => e.phase === "attente" || e.phase === "lecture";
export const DELAI_COURT = 3 * 60_000;
export const DELAI_LONG = 30 * 60_000;
export const TROP_LONGUE = "Trop longue, réessaie depuis Profil.";
/** Attente maximale, avant « Tout effacer », que les lectures coupées aient vraiment fini d'écrire. */
export const DELAI_ARRET = 30_000;
export const ARRET_IMPOSSIBLE = "Une lecture ne s'arrête pas : rien n'a été effacé, réessaie dans un instant.";

const REPOS: EtatSource = { phase: "repos", etape: "", fait: 0, total: 0, depuis: 0, fin: 0, message: "" };
const aucun = (): Etats => ({ garmin: REPOS, nolio: REPOS, strava: REPOS });

export function creerSynchro(sources: Record<SourceId, Source>) {
  let etats = aucun();
  let apres: () => Promise<unknown> = async () => undefined;
  let autoFait = false;
  let fileNavigateur: Promise<unknown> = Promise.resolve();
  const abonnes = new Set<() => void>();
  const actives = new Map<SourceId, { promesse: Promise<EtatSource>; passer: () => void }>();
  /** Les lectures vraiment en cours : une lecture passée ou trop longue peut écrire encore un moment. */
  const enVol = new Set<Promise<unknown>>();
  let arret = false;
  /** Avancée par « Tout effacer » : une décision de lancement prise avant ne démarre plus rien. */
  let generation = 0;

  /** Des sources qui finissent ensemble ne relisent pas la base chacune : une relecture à la fois, et une dernière si besoin. */
  let relecture: Promise<void> | null = null;
  let encore = false;
  /** Vrai pendant que « Tout effacer » coupe les lectures : rien à relire. */
  let muet = false;
  const relire = (): void => {
    if (muet) return;
    if (relecture) {
      encore = true;
      return;
    }
    relecture = apres().catch(() => undefined).then(() => {
      relecture = null;
      if (encore) {
        encore = false;
        relire();
      }
    });
  };

  const poser = (id: SourceId, e: Partial<EtatSource>) => {
    etats = { ...etats, [id]: { ...etats[id], ...e } };
    abonnes.forEach((f) => f());
  };

  function lancer(id: SourceId, { complet, longue = complet }: Lecture): Promise<EtatSource> {
    const deja = actives.get(id);
    if (deja) return deja.promesse;
    if (arret) return Promise.resolve(etats[id]);
    const source = sources[id];
    let finie = false;
    let commencee = false;
    let minuteur: ReturnType<typeof setTimeout> | undefined;
    let finir!: (phase: Phase, message: string) => void;
    const promesse = new Promise<EtatSource>((resoudre) => {
      finir = (phase, message) => {
        if (finie) return;
        finie = true;
        clearTimeout(minuteur);
        actives.delete(id);
        poser(id, { phase, message, fin: Date.now() });
        resoudre(etats[id]);
        // Même après un échec : ce qui a été lu avant est déjà en base.
        if (commencee) relire();
      };
    });
    /** Coupe vraiment la lecture côté Rust, sans attendre qu'elle s'en aperçoive : la suivante peut démarrer. */
    const couper = (phase: Phase, message: string) => {
      if (commencee) void source.annuler().catch(() => undefined);
      finir(phase, message);
    };
    const demarrer = () => {
      if (finie) return;
      commencee = true;
      poser(id, { phase: "lecture", etape: "Démarrage", depuis: Date.now() });
      minuteur = setTimeout(() => couper("echec", TROP_LONGUE), longue ? DELAI_LONG : DELAI_COURT);
      const lecture: Promise<unknown> = source.lire(complet, (p) => { if (!finie) poser(id, p); })
        .then((m) => finir("ok", m), (e) => finir("echec", texteErreur(e)))
        .finally(() => enVol.delete(lecture));
      enVol.add(lecture);
    };
    actives.set(id, { promesse, passer: () => couper("passee", "Passée.") });
    poser(id, { ...REPOS, phase: "attente", etape: "Attend le navigateur", depuis: Date.now() });
    if (source.navigateur && [...actives.keys()].some((x) => x !== id && sources[x].navigateur)) void fileNavigateur.then(demarrer);
    else demarrer();
    if (source.navigateur) fileNavigateur = Promise.all([fileNavigateur, promesse]);
    return promesse;
  }

  /** La lecture de fond d'une source, si elle a lieu d'être et que rien ne l'a déjà lancée. */
  const decider = (id: SourceId) => sources[id].auto().catch(() => null);
  const lancerSiVoulu = (id: SourceId, lecture: Lecture | null, vue: number) => { if (vue === generation && lecture && etats[id].phase === "repos") void lancer(id, lecture); };

  return {
    etats: (): Etats => etats,
    abonner: (f: () => void) => { abonnes.add(f); return () => { abonnes.delete(f); }; },
    /** Ce qu'il faut relire quand une source a fini. */
    brancher: (f: () => Promise<unknown>) => { apres = f; },
    lancer,
    passer: (id: SourceId) => actives.get(id)?.passer(),
    /** Une seule fois par ouverture de l'application. Garmin (HTTP) en parallèle ; Nolio puis Strava se suivent. */
    async lancerAuto(): Promise<void> {
      if (autoFait) return;
      autoFait = true;
      const vue = generation;
      await Promise.all([
        decider("garmin").then((l) => lancerSiVoulu("garmin", l, vue)),
        Promise.all([decider("nolio"), decider("strava")]).then(([n, s]) => { lancerSiVoulu("nolio", n, vue); lancerSiVoulu("strava", s, vue); }),
      ]);
    },
    /** « Tout effacer » : plus rien en cours ni à l'écran. Rend la main quand plus aucune lecture n'écrit, sinon échoue. */
    async reinitialiser(): Promise<void> {
      generation++;
      muet = true;
      encore = false;
      [...actives.values()].reverse().forEach((a) => a.passer());
      muet = false;
      etats = aucun();
      abonnes.forEach((f) => f());
      arret = true;
      let minuteur: ReturnType<typeof setTimeout> | undefined;
      try {
        await Promise.race([
          Promise.allSettled([...enVol]),
          new Promise((_, ko) => { minuteur = setTimeout(() => ko(new Error(ARRET_IMPOSSIBLE)), DELAI_ARRET); }),
        ]);
      } finally {
        clearTimeout(minuteur);
        arret = false;
      }
    },
  };
}

export const duree = (ms: number): string => {
  const s = Math.max(0, Math.floor(ms / 1000));
  return s < 60 ? `${s} s` : `${Math.floor(s / 60)} min ${String(s % 60).padStart(2, "0")}`;
};
export const etapeDe = (e: EtatSource): string => (e.total > 0 ? `${e.etape} ${e.fait}/${e.total}` : e.etape);

/** La phrase du bandeau : ce qu'on attend et depuis quand, sinon le bilan. null tant que rien n'a été lancé. */
export function resumeSynchro(etats: Etats, maintenant: number): string | null {
  const actives = SOURCES.filter((id) => enCoursDe(etats[id]));
  const montree = actives.find((id) => etats[id].phase === "lecture") ?? actives[0];
  if (montree) return `${NOM_SOURCE[montree]} · ${etapeDe(etats[montree])} · ${duree(maintenant - etats[montree].depuis)}`;
  const avec = (phase: Phase) => SOURCES.filter((id) => etats[id].phase === phase).map((id) => NOM_SOURCE[id]).join(", ");
  if (avec("echec")) return `${avec("echec")} : échec`;
  if (avec("passee")) return `${avec("passee")} : passé`;
  const fin = Math.max(...SOURCES.map((id) => (etats[id].phase === "ok" ? etats[id].fin : 0)));
  if (fin === 0) return null;
  const d = new Date(fin);
  return `À jour à ${d.getHours()} h ${String(d.getMinutes()).padStart(2, "0")}`;
}

const sourcesReelles: Record<SourceId, Source> = {
  garmin: {
    async auto() {
      if (!(await garmin.connecte())) return null;
      const complet = (await garmin.etat()).total === 0;
      // Le rattrapage des nouveaux champs relit tout l'historique : il lui faut le délai d'une lecture complète.
      return { complet, longue: complet || (await rattrapageGarmin()) };
    },
    lire: async (complet, progres) => resumeBilanGarmin(await garmin.synchroniser(complet, (etape, fait, total) => progres({ etape, fait, total }))),
    annuler: () => garmin.annuler(),
  },
  nolio: {
    navigateur: true,
    auto: async () => ((await nolio.etat()).total > 0 ? { complet: false } : null),
    lire: async (_, progres) => resumeBilan(await nolio.synchroniser((fait, total) => progres({ etape: "Période", fait, total }))),
    annuler: () => nolio.annuler(),
  },
  strava: {
    navigateur: true,
    auto: async () => ((await strava.etat()).total > 0 ? { complet: false } : null),
    lire: async (complet, progres) => resumeBilanStrava(await strava.synchroniser(complet, (fait, total) => progres({ etape: "Page", fait, total }))),
    annuler: () => strava.annuler(),
  },
};

export const synchro = creerSynchro(sourcesReelles);
