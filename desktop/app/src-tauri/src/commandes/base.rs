use super::{Base, avec_base, dossier_app};
use crate::depot::{self, Demo, Donnees, Ressenti};
use serde_json::{Map, Value};
use tauri::{AppHandle, Manager};

#[tauri::command]
pub async fn depot_charger(app: AppHandle) -> Result<Donnees, String> {
    avec_base(app, depot::charger).await
}

#[tauri::command]
pub async fn depot_role_definir(app: AppHandle, activity_id: i64, idx: i64, role: Option<String>) -> Result<(), String> {
    avec_base(app, move |c| depot::definir_role(c, activity_id, idx, role.as_deref())).await
}

#[tauri::command]
pub async fn depot_roles_effacer(app: AppHandle, activity_id: i64) -> Result<(), String> {
    avec_base(app, move |c| depot::effacer_roles(c, activity_id)).await
}

#[tauri::command]
pub async fn depot_categorie_definir(app: AppHandle, activity_id: i64, categorie: Option<String>) -> Result<(), String> {
    avec_base(app, move |c| depot::definir_categorie(c, activity_id, categorie.as_deref())).await
}

#[tauri::command]
pub async fn depot_ressenti_enregistrer(app: AppHandle, ressenti: Ressenti) -> Result<(), String> {
    avec_base(app, move |c| depot::enregistrer_ressenti(c, &ressenti)).await
}

#[tauri::command]
pub async fn depot_reglage_lire(app: AppHandle, cle: String) -> Result<Option<String>, String> {
    avec_base(app, move |c| depot::lire_reglage(c, &cle)).await
}

#[tauri::command]
pub async fn depot_reglage_ecrire(app: AppHandle, cle: String, valeur: String) -> Result<(), String> {
    avec_base(app, move |c| depot::ecrire_reglage(c, &cle, &valeur)).await
}

#[tauri::command]
pub async fn depot_etat_source(app: AppHandle, source: String) -> Result<Map<String, Value>, String> {
    avec_base(app, move |c| depot::etat_source(c, &source)).await
}

#[tauri::command]
pub async fn depot_tout_effacer(app: AppHandle) -> Result<(), String> {
    avec_base(app, depot::tout_effacer).await
}

/// Données de démonstration : refusé dans l'application installée.
#[tauri::command]
pub async fn depot_demo_charger(app: AppHandle, demo: Demo) -> Result<(), String> {
    if !cfg!(debug_assertions) {
        return Err("démonstration réservée au développement".into());
    }
    avec_base(app, move |c| depot::charger_demo(c, &demo)).await
}

#[tauri::command]
pub async fn db_infos(app: AppHandle) -> Result<(String, String), String> {
    avec_base(app, crate::base::infos).await
}

/// « Réessayer » : relance l'ouverture seulement si elle a échoué.
#[tauri::command]
pub fn db_rouvrir(app: AppHandle) -> Result<(), String> {
    let dossier = dossier_app(&app)?;
    if app.state::<Base>().0.reprendre() {
        std::thread::spawn(move || app.state::<Base>().0.fournir(crate::ouvrir_base(&dossier)));
    }
    Ok(())
}
