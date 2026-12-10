import { efPace, hrZonesOf } from "@foulee/core";
import { useData } from "../DataProvider";
import { Depliable } from "./Depliable";
import { fmtPace } from "../lib/format";

/** Les zones de fréquence cardiaque et l'allure en endurance fondamentale (dans Profil, comme les réglages du téléphone). */
export function MesZones() {
  const { data, analysis, today } = useData();
  // Sans aucune donnée, les zones ne reposeraient sur rien.
  if (data.seances.length === 0 && data.daily.length === 0) return null;
  const zones = hrZonesOf(analysis.refs);
  const ef = efPace(data.seances, analysis.refs, today);
  return (
    <Depliable titre="Mes zones">
      <ul className="m-0 mt-2.5 list-none p-0">
        {zones.map((z) => (
          <li key={z.number} className="flex justify-between gap-3 border-b-2 border-track py-1.5 last:border-b-0">
            <span>Z{z.number} · {z.name}</span><b className="whitespace-nowrap">{z.from} à {z.to} bpm</b>
          </li>
        ))}
      </ul>
      <p className="sub mb-0 mt-2">Réserve cardiaque : {Math.round(analysis.refs.rest)} bpm au repos, {Math.round(analysis.refs.max)} bpm au maximum.</p>
      <h3 className="mb-1 mt-4 text-[13px] font-black uppercase">Mon allure en EF</h3>
      {ef ? (
        <>
          <b className="block text-2xl font-black">{fmtPace(ef.speed)}</b>
          <span className="sub">{ef.runs} footing{ef.runs > 1 ? "s" : ""} en zone 2 sur 60 jours, FC moyenne {Math.round(ef.hr)} bpm</span>
        </>
      ) : <p className="sub m-0">Pas assez de footings en zone 2 sur les 60 derniers jours.</p>}
    </Depliable>
  );
}
