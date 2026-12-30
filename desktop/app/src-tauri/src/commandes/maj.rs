use crate::{maj, processus};
use tauri::AppHandle;

// ---------- Mise à jour (fichier installé remplacé par une nouvelle version) ----------

pub static MAJ_EN_ATTENTE: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/// Vrai si une nouvelle version a été posée par l'installeur depuis le lancement.
#[tauri::command]
pub fn maj_en_attente() -> bool {
    MAJ_EN_ATTENTE.load(std::sync::atomic::Ordering::SeqCst)
}

/// Relance l'appli sur le fichier installé (la nouvelle version), puis ferme celle-ci.
#[tauri::command]
pub fn maj_relancer(app: AppHandle) -> Result<(), String> {
    let chemin = maj::chemin_installe().ok_or("fichier de l'application introuvable")?;
    // La nouvelle instance ne doit pas nous trouver encore là, sinon elle quitterait aussitôt.
    tauri_plugin_single_instance::destroy(&app);
    maj::lancer_nouvelle_instance(&chemin)?;
    processus::NAVIGATEURS.fermer_tout();
    app.exit(0);
    Ok(())
}
