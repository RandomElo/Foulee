/** Le logo de l'appli (carré arrondi, tracé en M), repris de android/.../logo_neo.xml ; les couleurs suivent le thème. */
export function Logo() {
  return (
    <svg viewBox="0 0 32 32" width={32} height={32} aria-hidden>
      <path d="M8 0h16a8 8 0 0 1 8 8v16a8 8 0 0 1-8 8H8a8 8 0 0 1-8-8V8a8 8 0 0 1 8-8z" fill="#2A2A2A" />
      <path d="M8 22l5-12 4 8 3-5 4 9" fill="none" stroke="#F7D774" strokeWidth={2.5} strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Le lancement : bandeau et squelette (la même image que le HTML statique d'index.html), ou le message si la base ne s'ouvre pas. */
export function Demarrage({ erreur, onReessayer }: { erreur: string | null; onReessayer: () => void }) {
  return (
    <div className="flex min-h-full flex-col">
      <header className="band flex items-center px-4 py-2.5">
        <div className="flex h-10 items-center gap-2 text-lg font-black uppercase"><Logo />Foulée</div>
      </header>
      <main className="flex-1 p-5 max-[700px]:p-3">
        {erreur === null ? <Squelette /> : (
          <div className="card">
            <p className="m-0 mb-3 font-bold text-bad" role="alert">Lecture impossible : {erreur}</p>
            <button className="btn btn-main" onClick={onReessayer}>Réessayer</button>
          </div>
        )}
      </main>
    </div>
  );
}

/** La page en gris pendant la lecture des données : titre et cartes à leur place, pour que rien ne saute à l'arrivée. */
export function Squelette() {
  return (
    <div role="status" aria-label="Chargement" aria-busy="true">
      <div className="squelette h-8 w-40" />
      <div className="mt-4 grid grid-cols-[repeat(auto-fill,minmax(260px,1fr))] gap-4">
        {[0, 1, 2, 3, 4, 5].map((i) => <div key={i} className="card squelette-carte h-36" />)}
      </div>
    </div>
  );
}
