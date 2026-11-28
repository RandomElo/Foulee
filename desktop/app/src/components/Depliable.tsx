import type { CSSProperties, ReactNode } from "react";
import { Chevron } from "./Chevron";

/**
 * Le seul bloc dépliable de l'appli : un titre, un chevron à droite sur la même ligne, le contenu dessous. `carte` (par défaut) a son cadre,
 * `carte={false}` se glisse dans une carte existante. `action` : un bouton posé dans la ligne du titre, avant le chevron.
 */
export function Depliable({ titre, action, children, carte = true, ouvert, className = "", style }: {
  titre: ReactNode; action?: ReactNode; children: ReactNode; carte?: boolean; ouvert?: boolean; className?: string; style?: CSSProperties;
}) {
  return (
    <details className={`${carte ? "card" : ""} ${className}`} open={ouvert} style={style}>
      <summary><span className="mr-auto min-w-0">{titre}</span>{action}<Chevron /></summary>
      {children}
    </details>
  );
}
