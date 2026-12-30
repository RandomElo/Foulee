mod annulation;
mod base;
mod commandes;
mod dates;
mod depot;
mod garmin;
mod garmin_api;
mod import;
mod json;
mod maj;
mod mcp;
mod navigateur;
mod nolio;
mod processus;
mod secrets;
mod strava;
mod verrous;

use commandes::Base;
use rusqlite::Connection;
use tauri::{Emitter, Manager, RunEvent, WindowEvent};

/// Filet : la fenêtre est montrée même si l'interface ne l'a pas demandé à temps.
const ATTENTE_FENETRE: std::time::Duration = std::time::Duration::from_secs(3);

/// `Foulee --mcp` : serveur MCP en lecture seule sur stdin/stdout, sans fenêtre ni Tauri. Rend le code de sortie du processus.
pub fn lancer_mcp() -> i32 {
    mcp::lancer()
}

/// `Foulee --importer-classements <base>` : reprend une fois les types de séance choisis sur le téléphone. Rend le code de sortie.
pub fn lancer_import(telephone: &std::path::Path) -> i32 {
    match mcp::dossier_donnees().and_then(|d| ouvrir_base_existante(&d, secrets::cle_existante)).and_then(|pc| import::classements(&pc, telephone)) {
        Ok(n) => {
            println!("{n} classements repris du téléphone");
            0
        }
        Err(e) => {
            eprintln!("import des classements : {e}");
            1
        }
    }
}

/// Pour les commandes en ligne : la base et sa clé doivent déjà exister, rien n'est créé.
fn ouvrir_base_existante(dossier: &std::path::Path, cle: impl FnOnce() -> Result<String, String>) -> Result<Connection, String> {
    let chemin = dossier.join("foulee-chiffre.db");
    if !chemin.exists() {
        return Err("aucune base trouvée : ouvre Foulée une première fois".into());
    }
    base::ouvrir(&chemin, &cle()?)
}

fn ouvrir_base(dossier: &std::path::Path) -> Result<Connection, String> {
    std::fs::create_dir_all(dossier).map_err(|e| format!("dossier des données : {e}"))?;
    secrets::amorcer_depuis_env();
    let cle = secrets::cle_base()?;
    base::ouvrir(&dossier.join("foulee-chiffre.db"), &cle)
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        // En premier : un second lancement montre la fenêtre déjà ouverte et quitte avant d'ouvrir quoi que ce soit.
        .plugin(tauri_plugin_single_instance::init(|app, _args, _dossier| {
            if let Some(f) = app.get_webview_window("main") {
                let _ = f.unminimize();
                let _ = f.show();
                let _ = f.set_focus();
            }
        }))
        .setup(|app| {
            // Dossier de données propre à chaque système ; la clé vient du trousseau de l'OS.
            let dossier = app.path().app_data_dir()?;
            app.manage(Base(base::Ouverture::nouvelle()));
            // Rien de lent sur ce fil, sinon la fenêtre reste blanche : l'attente, le trousseau et la base passent à côté.
            let a = app.handle().clone();
            std::thread::spawn(move || {
                // Relancé par « Mettre à jour » : l'ancienne instance a un instant pour se fermer avant qu'on ouvre la base.
                std::thread::sleep(maj::attente_au_lancement());
                a.state::<Base>().0.fournir(ouvrir_base(&dossier));
            });
            let a = app.handle().clone();
            std::thread::spawn(move || {
                std::thread::sleep(ATTENTE_FENETRE);
                if let Some(f) = a.get_webview_window("main") {
                    if !f.is_visible().unwrap_or(false) {
                        let _ = f.show();
                    }
                }
            });
            // En développement, le binaire est recompilé en permanence : pas de surveillance (FOULEE_SURVEILLER_MAJ=chemin pour l'essayer).
            let a_surveiller = std::env::var_os("FOULEE_SURVEILLER_MAJ")
                .map(std::path::PathBuf::from)
                .or_else(|| if cfg!(debug_assertions) { None } else { maj::chemin_installe() });
            if let Some(chemin) = a_surveiller {
                let a = app.handle().clone();
                maj::surveiller(chemin, std::time::Duration::from_secs(3), std::sync::Arc::new(std::sync::atomic::AtomicBool::new(false)), move || {
                    commandes::maj::MAJ_EN_ATTENTE.store(true, std::sync::atomic::Ordering::SeqCst);
                    let _ = a.emit("maj-disponible", ());
                });
            }
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            commandes::base::depot_charger,
            commandes::base::depot_role_definir,
            commandes::base::depot_roles_effacer,
            commandes::base::depot_categorie_definir,
            commandes::base::depot_ressenti_enregistrer,
            commandes::base::depot_reglage_lire,
            commandes::base::depot_reglage_ecrire,
            commandes::base::depot_etat_source,
            commandes::base::depot_tout_effacer,
            commandes::base::depot_demo_charger,
            commandes::base::db_infos,
            commandes::base::db_rouvrir,
            commandes::secrets::secret_definir,
            commandes::secrets::secret_existe,
            commandes::secrets::secret_supprimer,
            commandes::navigateur::navigateur_etat,
            commandes::navigateur::navigateur_telecharger,
            commandes::navigateur::navigateur_annuler,
            commandes::navigateur::navigateur_tester,
            commandes::nolio::nolio_connecter,
            commandes::nolio::nolio_synchroniser,
            commandes::nolio::nolio_envoyer_rpe,
            commandes::nolio::nolio_annuler,
            commandes::strava::strava_annuler,
            commandes::strava::strava_connecter,
            commandes::strava::strava_code,
            commandes::strava::strava_abandonner,
            commandes::strava::strava_synchroniser,
            commandes::garmin::garmin_connecter,
            commandes::garmin::garmin_code,
            commandes::garmin::garmin_connecte,
            commandes::garmin::garmin_deconnecter,
            commandes::garmin::garmin_synchroniser,
            commandes::garmin::garmin_annuler,
            commandes::garmin::garmin_parcours,
            commandes::garmin::garmin_parcours_annuler,
            commandes::maj::maj_en_attente,
            commandes::maj::maj_relancer,
        ])
        .build(tauri::generate_context!())
        .expect("erreur au lancement de Foulée")
        // Aucun navigateur piloté ne survit à l'appli, même fermée en pleine synchronisation.
        .run(|_app, evenement| match evenement {
            RunEvent::ExitRequested { .. } | RunEvent::Exit => processus::NAVIGATEURS.fermer_tout(),
            RunEvent::WindowEvent { label, event: WindowEvent::Destroyed, .. } if label == "main" => processus::NAVIGATEURS.fermer_tout(),
            _ => {}
        });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn l_import_ne_cree_ni_cle_ni_base() {
        let d = std::env::temp_dir().join(format!("foulee-sans-base-{}", std::process::id()));
        let e = ouvrir_base_existante(&d, || panic!("la clé ne doit pas être demandée")).unwrap_err();
        assert!(e.starts_with("aucune base"), "{e}");
        assert!(!d.exists(), "rien n'est créé");
    }
}
