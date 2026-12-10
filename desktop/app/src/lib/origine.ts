/** D'où une fiche a été ouverte, passé dans `location.state` : le retour y revient et le dit. */
export interface Origine { depuis: string }

const NOMS: Record<string, string> = { "/": "Accueil", "/activites": "Activités", "/a-classer": "À classer" };

/** L'écran de retour d'une fiche. `connue` : la fiche a été ouverte depuis cet écran, un cran en arrière suffit. */
export function origineDe(state: unknown): { to: string; libelle: string; connue: boolean } {
  const depuis = (state as Partial<Origine> | null)?.depuis;
  const nom = typeof depuis === "string" ? NOMS[depuis.split("?")[0]] : undefined;
  return nom ? { to: depuis!, libelle: nom, connue: true } : { to: "/activites", libelle: "Activités", connue: false };
}
