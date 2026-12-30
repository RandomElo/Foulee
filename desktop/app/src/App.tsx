import { CircleUser, Footprints, HeartPulse, House, RefreshCw } from "lucide-react";
import { useEffect, useLayoutEffect, useRef } from "react";
import { PastilleSynchro } from "./components/PastilleSynchro";
import { Demarrage, Logo } from "./components/Squelette";
import { NavLink, Route, Routes, useLocation, useNavigationType } from "react-router-dom";
import { useData } from "./DataProvider";
import { viderParcours } from "./lib/useParcours";
import { relancer, useMiseAJour } from "./ipc/maj";
import { Accueil } from "./screens/Accueil";
import { Activites } from "./screens/Activites";
import { Fiche } from "./screens/Fiche";
import { Onboarding } from "./screens/Onboarding";
import { Forme } from "./screens/Forme";
import { AClasser } from "./screens/AClasser";
import { Prompt } from "./screens/Prompt";
import { Reglages } from "./screens/Reglages";

/** Un nouvel écran commence en haut ; le retour arrière rend la position où on l'avait laissé, une fois les données là. */
function Defilement() {
  const { key } = useLocation();
  const type = useNavigationType();
  const { loading } = useData();
  const positions = useRef(new Map<string, number>());
  useEffect(() => { window.history.scrollRestoration = "manual"; }, []);
  useLayoutEffect(() => {
    if (loading) return;
    window.scrollTo(0, type === "POP" ? (positions.current.get(key) ?? 0) : 0);
    // Notée à chaque défilement : au moment de partir, la page a déjà changé.
    const noter = () => positions.current.set(key, window.scrollY);
    noter();
    window.addEventListener("scroll", noter, { passive: true });
    return () => window.removeEventListener("scroll", noter);
  }, [key, type, loading]);
  return null;
}

export default function App() {
  const { prenom, data, onboarde, error, reessayer } = useData();
  const majDispo = useMiseAJour();
  const demo = data.seances.length > 0 && data.seances.every((s) => s.source === "demo");
  const tabs = [
    { to: "/", label: "Accueil", icon: House, end: true },
    { to: "/activites", label: "Activités", icon: Footprints, end: false },
    { to: "/forme", label: "Forme", icon: HeartPulse, end: false },
    { to: "/reglages", label: prenom || "Profil", icon: CircleUser, end: false },
  ];
  useEffect(() => { if (onboarde === false) viderParcours(); }, [onboarde]);
  // Tant que la base n'est pas lue : la même image qu'avant le JavaScript, rien d'autre.
  if (onboarde === null) return <Demarrage erreur={error} onReessayer={reessayer} />;
  if (onboarde === false) return <main className="flex min-h-full flex-col"><Onboarding /></main>;
  return (
    <div className="flex min-h-full flex-col">
      <header className="band flex flex-wrap items-center gap-1.5 px-4 py-2.5">
        <div className="mr-3 flex h-10 items-center gap-2 text-lg font-black uppercase max-[900px]:mr-0"><Logo />Foulée</div>
        <nav aria-label="Principal" className="flex flex-wrap items-center gap-1">
          {tabs.map(({ to, label, icon: Icon, end }) => (
            <NavLink key={to} to={to} end={end} className="tab"><Icon size={20} aria-hidden /><span className="max-[900px]:hidden">{label}</span></NavLink>
          ))}
        </nav>
        <div className="ml-auto flex flex-wrap items-center gap-2">
          <PastilleSynchro />
          {majDispo ? <button className="btn btn-main whitespace-nowrap" onClick={() => void relancer()}><RefreshCw size={16} aria-hidden className="mr-1.5 inline" />Mettre à jour</button> : null}
          {demo ? <span className="pill !bg-card !text-ink">Données de démo</span> : data.seances.length === 0 ? <span className="pill">Aucune source</span> : null}
        </div>
      </header>
      <main className="flex-1 p-5 max-[700px]:p-3">
        <Defilement />
        <Routes>
          <Route path="/" element={<Accueil />} />
          <Route path="/activites" element={<Activites />} />
          <Route path="/activites/:id" element={<Fiche />} />
          <Route path="/prompt" element={<Prompt />} />
          <Route path="/a-classer" element={<AClasser />} />
          <Route path="/forme" element={<Forme />} />
          <Route path="/reglages" element={<Reglages />} />
          <Route path="*" element={<Accueil />} />
        </Routes>
      </main>
    </div>
  );
}
