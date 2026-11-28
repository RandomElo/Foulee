import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ARRET_IMPOSSIBLE, creerSynchro, DELAI_ARRET, DELAI_COURT, DELAI_LONG, resumeSynchro, TROP_LONGUE, type Source, type SourceId } from "./synchro";

/** Une source factice : elle ne finit que quand le test le dit. */
function factice(journal: string[], nom: string, options: Partial<Source> = {}) {
  let finir!: (m: string) => void;
  let echouer!: (e: Error) => void;
  const source: Source = {
    auto: async () => ({ complet: false }),
    lire: (_, progres) => { journal.push(`${nom} démarre`); progres({ etape: "Tours", fait: 12, total: 30 }); return new Promise((ok, ko) => { finir = ok; echouer = ko; }); },
    annuler: async () => { journal.push(`${nom} annulée`); },
    ...options,
  };
  return { source, finir: (m = "ok") => finir(m), echouer: (m: string) => echouer(new Error(m)) };
}

function monter(options: Partial<Record<SourceId, Partial<Source>>> = {}) {
  const journal: string[] = [];
  const garmin = factice(journal, "garmin", options.garmin);
  const nolio = factice(journal, "nolio", { navigateur: true, ...options.nolio });
  const strava = factice(journal, "strava", { navigateur: true, ...options.strava });
  const s = creerSynchro({ garmin: garmin.source, nolio: nolio.source, strava: strava.source });
  const relire = vi.fn(async () => undefined);
  s.brancher(relire);
  return { s, journal, garmin, nolio, strava, relire };
}
const tick = () => vi.advanceTimersByTimeAsync(0);

describe("synchronisation au lancement", () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => { vi.useRealTimers(); });

  it("lit Garmin à part, Nolio puis Strava, et relit la base après chaque source", async () => {
    const { s, journal, garmin, nolio, strava, relire } = monter();
    await s.lancerAuto();
    expect(journal).toEqual(["garmin démarre", "nolio démarre"]);
    expect(s.etats().strava.phase).toBe("attente");
    nolio.finir("Déjà à jour.");
    await tick();
    expect(journal).toContain("strava démarre");
    expect(relire).toHaveBeenCalledTimes(1);
    garmin.finir(); strava.finir();
    await tick();
    expect(relire).toHaveBeenCalledTimes(3);
    expect(s.etats().nolio).toMatchObject({ phase: "ok", message: "Déjà à jour." });
    // Une seule fois par ouverture.
    await s.lancerAuto();
    expect(journal.filter((l) => l.endsWith("démarre"))).toHaveLength(3);
  });

  it("ne lance pas une source jamais connectée", async () => {
    const { s, journal } = monter({ garmin: { auto: async () => null }, nolio: { auto: async () => { throw new Error("base"); } } });
    await s.lancerAuto();
    expect(journal).toEqual(["strava démarre"]);
    expect(s.etats().garmin.phase).toBe("repos");
  });

  it("arrête une source au bout de 3 minutes et passe à la suivante", async () => {
    const { s, journal } = monter();
    await s.lancerAuto();
    await vi.advanceTimersByTimeAsync(DELAI_COURT - 1);
    expect(s.etats().nolio.phase).toBe("lecture");
    await vi.advanceTimersByTimeAsync(1);
    expect(s.etats().nolio).toMatchObject({ phase: "echec", message: TROP_LONGUE });
    expect(journal).toContain("nolio annulée");
    expect(journal).toContain("strava démarre");
    // Le délai de Strava part de son démarrage, pas de sa mise en attente.
    expect(s.etats().strava.phase).toBe("lecture");
  });

  it("laisse plus de temps à une lecture complète", async () => {
    const { s } = monter();
    void s.lancer("garmin", { complet: true });
    await vi.advanceTimersByTimeAsync(DELAI_COURT);
    expect(s.etats().garmin.phase).toBe("lecture");
    await vi.advanceTimersByTimeAsync(DELAI_LONG);
    expect(s.etats().garmin.phase).toBe("echec");
  });

  it("« Passer » arrête vraiment la source et démarre la suivante, même si la lecture passée ne répond plus", async () => {
    const { s, journal, nolio, relire } = monter();
    await s.lancerAuto();
    s.passer("nolio");
    await tick();
    expect(journal).toEqual(["garmin démarre", "nolio démarre", "nolio annulée", "strava démarre"]);
    expect(s.etats().nolio.phase).toBe("passee");
    expect(relire).toHaveBeenCalledTimes(1);
    // La réponse tardive de la source passée ne change plus rien.
    nolio.finir("trop tard");
    await tick();
    expect(s.etats().nolio.phase).toBe("passee");
    expect(relire).toHaveBeenCalledTimes(1);
  });

  it("passer une source encore en attente ne coupe rien d'autre et ne la démarre jamais", async () => {
    const { s, journal, nolio } = monter();
    await s.lancerAuto();
    s.passer("strava");
    nolio.finir();
    await tick();
    expect(journal).toEqual(["garmin démarre", "nolio démarre"]);
    expect(s.etats().strava.phase).toBe("passee");
  });

  it("garde la file du navigateur quand la source du milieu est passée puis relancée", async () => {
    const { s, journal, nolio } = monter();
    await s.lancerAuto();
    s.passer("strava");
    void s.lancer("strava", { complet: false });
    await tick();
    expect(journal).not.toContain("strava démarre");
    nolio.finir();
    await tick();
    expect(journal).toContain("strava démarre");
  });

  it("l'échec d'une source n'arrête pas les autres", async () => {
    const { s, garmin, nolio, strava } = monter();
    await s.lancerAuto();
    garmin.echouer("Garmin est injoignable");
    nolio.echouer("hors ligne");
    await tick();
    expect(s.etats().garmin).toMatchObject({ phase: "echec", message: "Garmin est injoignable" });
    expect(s.etats().strava.phase).toBe("lecture");
    strava.finir();
    await tick();
    expect(resumeSynchro(s.etats(), Date.now())).toBe("Garmin, Nolio : échec");
  });

  it("ne lit jamais deux fois la même source en même temps", async () => {
    const { s, journal } = monter();
    await s.lancerAuto();
    expect(s.lancer("garmin", { complet: false })).toBe(s.lancer("garmin", { complet: true }));
    expect(journal.filter((l) => l === "garmin démarre")).toHaveLength(1);
  });

  it("« Tout effacer » coupe les lectures sans en démarrer d'autres", async () => {
    const { s, journal, relire } = monter();
    await s.lancerAuto();
    void s.reinitialiser().catch(() => undefined);
    await tick();
    expect(journal).toEqual(["garmin démarre", "nolio démarre", "nolio annulée", "garmin annulée"]);
    expect(relire).not.toHaveBeenCalled();
    expect(resumeSynchro(s.etats(), Date.now())).toBeNull();
  });

  it("« Tout effacer » attend que les lectures coupées aient fini d'écrire, y compris celles déjà passées", async () => {
    const { s, garmin, nolio } = monter();
    await s.lancerAuto();
    s.passer("nolio");
    await tick();
    let fini = false;
    const refus = expect(s.reinitialiser().then(() => { fini = true; })).rejects.toThrow(ARRET_IMPOSSIBLE);
    await tick();
    // La dernière à avoir démarré (Strava, après le « Passer ») et Garmin écrivent encore, comme Nolio.
    garmin.finir();
    await tick();
    expect(fini).toBe(false);
    // Rien ne peut démarrer pendant l'arrêt.
    void s.lancer("garmin", { complet: false });
    expect(s.etats().garmin.phase).toBe("repos");
    nolio.finir();
    await tick();
    expect(fini).toBe(false);
    await vi.advanceTimersByTimeAsync(DELAI_ARRET);
    await refus;
  });

  it("« Tout effacer » continue dès que la dernière écriture est finie", async () => {
    const { s, garmin } = monter({ nolio: { auto: async () => null }, strava: { auto: async () => null } });
    await s.lancerAuto();
    let fini = false;
    void s.reinitialiser().then(() => { fini = true; });
    await tick();
    expect(fini).toBe(false);
    garmin.finir();
    await tick();
    expect(fini).toBe(true);
  });

  it("dit dans le bandeau ce qu'on attend et depuis quand, puis l'heure", async () => {
    vi.setSystemTime(new Date(2026, 10, 28, 9, 41, 0));
    const { s, garmin } = monter({ nolio: { auto: async () => null }, strava: { auto: async () => null } });
    expect(resumeSynchro(s.etats(), Date.now())).toBeNull();
    await s.lancerAuto();
    await vi.advanceTimersByTimeAsync(40_000);
    expect(resumeSynchro(s.etats(), Date.now())).toBe("Garmin · Tours 12/30 · 40 s");
    expect(resumeSynchro(s.etats(), Date.now() + 25_000)).toBe("Garmin · Tours 12/30 · 1 min 05");
    await vi.advanceTimersByTimeAsync(80_000);
    garmin.finir();
    await tick();
    expect(resumeSynchro(s.etats(), Date.now())).toBe("À jour à 9 h 43");
  });
});
