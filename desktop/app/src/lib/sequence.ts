/** Chaque appel rend un test « suis-je toujours le dernier ? » : la réponse d'un chargement plus ancien s'ignore. */
export function sequence(): () => () => boolean {
  let dernier = 0;
  return () => {
    const moi = ++dernier;
    return () => moi === dernier;
  };
}
