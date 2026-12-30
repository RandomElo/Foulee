//! Les commandes appelées par l'interface, une famille par module. Elles ne font que préparer et appeler les modules métier.

pub mod base;
pub mod garmin;
pub mod maj;
pub mod navigateur;
pub mod nolio;
pub mod secrets;
pub mod strava;

use rusqlite::Connection;
use tauri::{AppHandle, Manager};

/// Connexion unique à la base chiffrée, partagée entre les commandes. Elle s'ouvre sur un fil à part, après la fenêtre.
pub struct Base(pub crate::base::Ouverture<Connection>);

/// Délai maximum d'attente de la base par une commande (trousseau lent ou verrouillé).
const ATTENTE_BASE: std::time::Duration = std::time::Duration::from_secs(10);

pub fn verrou(b: &Base) -> Result<std::sync::MutexGuard<'_, Connection>, String> {
    b.0.attendre(ATTENTE_BASE)
}

/// Une tâche sur la base, hors du fil de l'interface : attendre la base ne fige jamais la fenêtre.
pub async fn avec_base<R: Send + 'static>(app: AppHandle, f: impl FnOnce(&Connection) -> Result<R, String> + Send + 'static) -> Result<R, String> {
    tauri::async_runtime::spawn_blocking(move || f(&*verrou(app.state::<Base>().inner())?)).await.map_err(|e| e.to_string())?
}

pub fn dossier_app(app: &AppHandle) -> Result<std::path::PathBuf, String> {
    app.path().app_data_dir().map_err(|e| e.to_string())
}

#[derive(Clone, serde::Serialize)]
pub struct Progression {
    pub recus: u64,
    pub total: u64,
}
