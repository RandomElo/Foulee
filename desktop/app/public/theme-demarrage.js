// Chargé en premier dans <head> (le CSP interdit les scripts en ligne) : pose le thème gardé en cache avant la première peinture.
// Même règle que resolveTheme (src/theme/themes.ts), vérifiée par src/demarrage.test.ts.
(function () {
  var choix = null;
  try { choix = JSON.parse(localStorage.getItem("foulee-theme")); } catch (e) { /* pas de cache : le thème par défaut */ }
  var theme = "neo-light";
  if (choix && choix.family === "foulee") {
    var sombre = choix.mode === "dark" || (choix.mode !== "light" && window.matchMedia("(prefers-color-scheme: dark)").matches);
    theme = sombre ? "foulee-dark" : "foulee-light";
  }
  document.documentElement.dataset.theme = theme;
})();
