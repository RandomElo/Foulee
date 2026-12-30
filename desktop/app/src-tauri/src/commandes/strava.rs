use super::{Base, Progression, dossier_app, nolio::navigateur_choisi, verrou};
use crate::dates::aujourd_hui;
use crate::strava;
use crate::verrous::{OccupeNavigateur, STRAVA_ANNULER};
use tauri::{AppHandle, Emitter, Manager};

fn profil_strava(app: &AppHandle) -> Result<std::path::PathBuf, String> {
    Ok(dossier_app(app)?.join("navigateur").join("profils").join("strava"))
}

/// Connexion Strava commencée : le navigateur sans fenêtre attend le code reçu par e-mail. Garde aussi le verrou du navigateur jusqu'à la fin ou l'abandon.
static STRAVA_EN_ATTENTE: std::sync::Mutex<Option<(strava::Connexion, OccupeNavigateur)>> = std::sync::Mutex::new(None);

/// Connexion à Strava par e-mail et code à usage unique (Google refuse les navigateurs pilotés, donc pas de connexion Google). Saisit l'e-mail dans le
/// navigateur sans fenêtre et demande le code. Rend « ok » (session déjà valide) ou « code » : le code arrive par e-mail, à saisir avec `strava_code`.
#[tauri::command]
pub async fn strava_connecter(app: AppHandle, email: String) -> Result<String, String> {
    if email.trim().is_empty() || !email.contains('@') {
        return Err("saisis l'adresse e-mail de ton compte Strava".into());
    }
    let annule = STRAVA_ANNULER.jeton();
    // Une connexion déjà en attente est abandonnée avant d'en commencer une autre.
    strava_abandonner();
    let (exe, profil) = (navigateur_choisi(&app)?, profil_strava(&app)?);
    tauri::async_runtime::spawn_blocking(move || {
        let occupe = OccupeNavigateur::attendre(&app, "Strava", &annule)?;
        let (connexion, etape) = strava::demarrer_connexion(&exe, &profil, strava::ORIGINE, email.trim(), true, &annule, std::time::Duration::from_secs(60))?;
        match (connexion, etape) {
            (Some(c), strava::Etape::CodeRequis) => {
                *STRAVA_EN_ATTENTE.lock().map_err(|_| "état de connexion verrouillé".to_string())? = Some((c, occupe));
                Ok("code".to_string())
            }
            _ => Ok("ok".to_string()),
        }
    })
    .await
    .map_err(|e| e.to_string())?
}

/// Termine la connexion Strava avec le code reçu par e-mail. Un code refusé laisse la connexion en attente : on peut en ressaisir un.
#[tauri::command]
pub async fn strava_code(code: String) -> Result<(), String> {
    let en_attente = STRAVA_EN_ATTENTE.lock().map_err(|_| "état de connexion verrouillé".to_string())?.take();
    let Some((mut connexion, occupe)) = en_attente else {
        return Err("aucune connexion Strava en cours : recommence".into());
    };
    let annule = STRAVA_ANNULER.jeton();
    tauri::async_runtime::spawn_blocking(move || match strava::envoyer_code(&mut connexion, &code, &annule, std::time::Duration::from_secs(45)) {
        Ok(()) => {
            connexion.fermer();
            drop(occupe);
            Ok(())
        }
        Err(e) => {
            if e == "connexion annulée" {
                connexion.fermer();
                drop(occupe);
            } else if let Ok(mut g) = STRAVA_EN_ATTENTE.lock() {
                *g = Some((connexion, occupe));
            }
            Err(e)
        }
    })
    .await
    .map_err(|e| e.to_string())?
}

/// Abandonne une connexion Strava en attente du code : ferme le navigateur et libère le verrou.
#[tauri::command]
pub fn strava_abandonner() {
    let pris = STRAVA_EN_ATTENTE.lock().ok().and_then(|mut g| g.take());
    if let Some((c, occupe)) = pris {
        c.fermer();
        drop(occupe);
    }
}

/// Lit la liste des activités Strava sans fenêtre, une page toutes les 3 secondes. `complet` : toute la liste ; sinon seulement les pages récentes.
#[tauri::command]
pub async fn strava_synchroniser(app: AppHandle, complet: bool) -> Result<strava::Bilan, String> {
    let (exe, profil) = (navigateur_choisi(&app)?, profil_strava(&app)?);
    let a = app.clone();
    let annule = STRAVA_ANNULER.jeton();
    tauri::async_runtime::spawn_blocking(move || {
        let _occupe = OccupeNavigateur::attendre(&a, "Strava", &annule)?;
        let aujourdhui = aujourd_hui();
        let base = a.state::<Base>();
        let evenements = a.clone();
        strava::synchroniser(
            &exe,
            &profil,
            strava::ORIGINE,
            complet,
            strava::PAUSE_ENTRE_PAGES,
            &annule,
            |acts| strava::enregistrer(&*verrou(base.inner())?, acts, &aujourdhui),
            |fait, total| {
                let _ = evenements.emit("strava-progression", Progression { recus: fait as u64, total: total as u64 });
            },
        )
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub fn strava_annuler() {
    STRAVA_ANNULER.annuler();
}
