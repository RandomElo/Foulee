use super::{dossier_app, Progression};
use crate::navigateur;
use crate::verrous::TelechargementPris;
use tauri::{AppHandle, Emitter};

#[derive(serde::Serialize)]
pub struct EtatNavigateur {
    installes: Vec<navigateur::Detecte>,
    /// Le navigateur qui serait utilisé maintenant (copie téléchargée en premier, sinon un Chromium installé).
    choisi: Option<navigateur::Detecte>,
    copie_telechargee: bool,
    version_epinglee: &'static str,
    /// Taille du téléchargement en octets, absente si Chrome for Testing n'existe pas pour ce système.
    taille_telechargement: Option<u64>,
}

#[tauri::command]
pub fn navigateur_etat(app: AppHandle) -> Result<EtatNavigateur, String> {
    let d = dossier_app(&app)?;
    let choisi = navigateur::choisir(&d);
    Ok(EtatNavigateur {
        installes: navigateur::detecter(),
        copie_telechargee: choisi.as_ref().is_some_and(|c| c.nom.starts_with("Chrome for Testing")),
        choisi,
        version_epinglee: navigateur::VERSION,
        taille_telechargement: navigateur::plateforme().map(|p| p.taille),
    })
}

/// Télécharge Chrome for Testing (vérifié par SHA-256). Progression par l'événement `navigateur-progression`. Un seul à la fois.
#[tauri::command]
pub async fn navigateur_telecharger(app: AppHandle) -> Result<String, String> {
    let _pris = TelechargementPris::prendre().ok_or("un téléchargement est déjà en cours")?;
    let d = dossier_app(&app)?;
    let a = app.clone();
    let r = tauri::async_runtime::spawn_blocking(move || {
        let mut dernier = std::time::Instant::now() - std::time::Duration::from_secs(1);
        navigateur::installer_cft(&d, |recus, total| {
            if dernier.elapsed() >= std::time::Duration::from_millis(200) || recus == total {
                dernier = std::time::Instant::now();
                let _ = a.emit("navigateur-progression", Progression { recus, total });
            }
        })
    })
    .await
    .map_err(|e| e.to_string())?;
    r.map(|p| p.to_string_lossy().into_owned())
}

#[tauri::command]
pub fn navigateur_annuler() {
    navigateur::ANNULER.store(true, std::sync::atomic::Ordering::SeqCst);
}

/// Lance le navigateur choisi sans fenêtre avec un profil de test, lit sa version, le referme.
#[tauri::command]
pub async fn navigateur_tester(app: AppHandle) -> Result<String, String> {
    let d = dossier_app(&app)?;
    tauri::async_runtime::spawn_blocking(move || {
        let nav = navigateur::choisir(&d).ok_or("aucun navigateur disponible : installe Chrome, Edge ou Chromium, ou télécharge Chrome for Testing")?;
        let mut s = navigateur::lancer(std::path::Path::new(&nav.chemin), &d.join("navigateur").join("profils").join("test"), false, "about:blank")?;
        let v = s.version();
        s.fermer();
        v.map(|v| format!("{} ({v})", nav.nom))
    })
    .await
    .map_err(|e| e.to_string())?
}
