import { useData } from "../DataProvider";

/** La photo de profil Garmin, ronde ; sans photo, l'initiale du prénom. */
export function Avatar() {
  const { photo, prenom } = useData();
  const cadre = "size-14 shrink-0 rounded-full border-[length:var(--outline)] border-line";
  // Seule une image rangée par l'appli est affichée (le CSP n'autorise de toute façon que `data:`).
  if (photo.startsWith("data:image/")) return <img src={photo} alt="" className={`${cadre} object-cover`} />;
  return <div aria-hidden className={`${cadre} grid place-items-center bg-sky text-[22px] font-black text-fill-ink`}>{(prenom || "F").charAt(0).toUpperCase()}</div>;
}
