use super::{Base, Progression, dossier_app, verrou};
use crate::dates::{aujourd_hui, decaler};
use crate::verrous::{NAV_ANNULER, OccupeNavigateur};
use crate::{navigateur, nolio};
use tauri::{AppHandle, Emitter, Manager};

pub(super) fn navigateur_choisi(app: &AppHandle) -> Result<std::path::PathBuf, String> {
    let nav =
        navigateur::choisir(&dossier_app(app)?).ok_or("aucun navigateur disponible : installe Chrome, Edge ou Chromium, ou télécharge Chrome for Testing")?;
    Ok(std::path::PathBuf::from(nav.chemin))
}

fn profil_nolio(app: &AppHandle) -> Result<std::path::PathBuf, String> {
    Ok(dossier_app(app)?.join("navigateur").join("profils").join("nolio"))
}

/// Connecte Nolio avec l'e-mail et le mot de passe saisis dans l'appli, dans le navigateur sans fenêtre. Rien n'est gardé : seule la session du profil reste.
#[tauri::command]
pub async fn nolio_connecter(app: AppHandle, email: String, mot_de_passe: String) -> Result<(), String> {
    if email.trim().is_empty() || mot_de_passe.is_empty() {
        return Err("saisis l'e-mail et le mot de passe de ton compte Nolio".into());
    }
    let (exe, profil) = (navigateur_choisi(&app)?, profil_nolio(&app)?);
    let annule = NAV_ANNULER.jeton();
    tauri::async_runtime::spawn_blocking(move || {
        let _occupe = OccupeNavigateur::attendre(&app, "Nolio", &annule)?;
        nolio::connecter(&exe, &profil, nolio::ORIGINE, email.trim(), &mot_de_passe, &annule, std::time::Duration::from_secs(60))
    })
    .await
    .map_err(|e| e.to_string())?
}

/// Lit le calendrier Nolio (35 jours passés, 200 à venir ; commentaires et structures jusqu'à 21 jours à venir) sans fenêtre.
/// Écrit le RPE d'une séance sur Nolio (option de l'utilisateur). La séance Nolio est retrouvée par sa date et son heure de départ.
#[tauri::command]
pub async fn nolio_envoyer_rpe(app: AppHandle, date: String, heure: Option<String>, rpe: i64) -> Result<(), String> {
    let (exe, profil) = (navigateur_choisi(&app)?, profil_nolio(&app)?);
    let a = app.clone();
    let annule = NAV_ANNULER.jeton();
    tauri::async_runtime::spawn_blocking(move || {
        let id = nolio::choisir_seance(&*verrou(a.state::<Base>().inner())?, &date, heure.as_deref())?;
        let _occupe = OccupeNavigateur::attendre(&a, "Nolio", &annule)?;
        nolio::ecrire_rpe(&exe, &profil, nolio::ORIGINE, id, rpe, &annule)
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub async fn nolio_synchroniser(app: AppHandle) -> Result<nolio::Bilan, String> {
    let (exe, profil) = (navigateur_choisi(&app)?, profil_nolio(&app)?);
    let a = app.clone();
    let annule = NAV_ANNULER.jeton();
    tauri::async_runtime::spawn_blocking(move || {
        let _occupe = OccupeNavigateur::attendre(&a, "Nolio", &annule)?;
        let aujourdhui = aujourd_hui();
        let (debut, fin, fiches) = (decaler(&aujourdhui, -35)?, decaler(&aujourdhui, 200)?, decaler(&aujourdhui, 21)?);
        let base = a.state::<Base>();
        let evenements = a.clone();
        nolio::synchroniser(
            &exe,
            &profil,
            nolio::ORIGINE,
            &debut,
            &fin,
            &fiches,
            &annule,
            |evs| nolio::enregistrer(&*verrou(base.inner())?, evs, &aujourdhui),
            |fait, total| {
                let _ = evenements.emit("nolio-progression", Progression { recus: fait as u64, total: total as u64 });
            },
        )
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub fn nolio_annuler() {
    NAV_ANNULER.annuler();
}
