use super::{Base, avec_base, verrou};
use crate::verrous::{GARMIN_ANNULER, OccupeGarmin, UsageGarmin, usage_garmin};
use crate::{garmin, garmin_api, secrets};
use std::sync::Mutex;
use tauri::{AppHandle, Emitter, Manager};

#[derive(Clone, serde::Serialize)]
pub struct ProgressionGarmin {
    etape: String,
    fait: u64,
    total: u64,
}

/// La connexion en cours quand Garmin a demandé un code de vérification : le client garde ses cookies jusqu'à la saisie du code.
static GARMIN_EN_ATTENTE: Mutex<Option<garmin_api::Client>> = Mutex::new(None);

fn jetons_garmin() -> Result<Option<garmin_api::Jetons>, String> {
    Ok(match (secrets::lire("garmin-oauth1-token")?, secrets::lire("garmin-oauth1-secret")?) {
        (Some(t), Some(s)) => Some(garmin_api::Jetons { oauth1_token: t, oauth1_secret: s }),
        _ => None,
    })
}

/// Un client qui connaît la dernière clé publique de l'appli Garmin.
fn client_garmin(jetons: Option<garmin_api::Jetons>) -> Result<garmin_api::Client, String> {
    let mut client = garmin_api::Client::nouveau(garmin_api::Hotes::reels(), jetons)?;
    client.repli = secrets::lire("garmin-consommateur-cle")?.zip(secrets::lire("garmin-consommateur-secret")?);
    Ok(client)
}

/// Garde la clé qui vient de servir ; un trousseau qui refuse ne gêne pas la lecture.
fn garder_cle(client: &garmin_api::Client) {
    if let Some((cle, secret)) = client.cle_utilisee() {
        let _ = secrets::garder_interne("garmin-consommateur-cle", cle).and_then(|()| secrets::garder_interne("garmin-consommateur-secret", secret));
    }
}

fn garder_jetons_garmin(client: &garmin_api::Client) -> Result<(), String> {
    garder_cle(client);
    let j = client.jetons().ok_or("Garmin n'a pas donné de jeton")?;
    secrets::definir("garmin-oauth1-token", &j.oauth1_token)?;
    secrets::definir("garmin-oauth1-secret", &j.oauth1_secret)
}

/// Connexion à Garmin avec l'e-mail et le mot de passe saisis dans l'appli (jamais gardés : seul le jeton va dans le trousseau).
/// Rend « ok », ou « code:email » (ou sms…) quand Garmin demande un code de vérification : l'appelant le saisit puis appelle `garmin_code`.
#[tauri::command]
pub async fn garmin_connecter(email: String, mot_de_passe: String) -> Result<String, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let _occupe = OccupeGarmin::prendre()?;
        let mut client = client_garmin(None)?;
        match client.connecter(email.trim(), &mot_de_passe)? {
            garmin_api::Connexion::Faite => {
                garder_jetons_garmin(&client)?;
                Ok("ok".to_string())
            }
            garmin_api::Connexion::CodeRequis(methode) => {
                *GARMIN_EN_ATTENTE.lock().map_err(|_| "état de connexion verrouillé".to_string())? = Some(client);
                Ok(format!("code:{methode}"))
            }
        }
    })
    .await
    .map_err(|e| e.to_string())?
}

/// Termine la connexion avec le code de vérification envoyé par Garmin.
#[tauri::command]
pub async fn garmin_code(code: String) -> Result<(), String> {
    tauri::async_runtime::spawn_blocking(move || {
        let mut client = GARMIN_EN_ATTENTE
            .lock()
            .map_err(|_| "état de connexion verrouillé".to_string())?
            .take()
            .ok_or("Aucune connexion en attente : recommence depuis le début")?;
        match client.verifier_code(code.trim()) {
            Ok(()) => garder_jetons_garmin(&client),
            Err(garmin_api::ErreurGarmin::Auth(m)) => {
                // Code refusé : on garde la connexion en attente pour permettre une nouvelle saisie.
                *GARMIN_EN_ATTENTE.lock().map_err(|_| "état de connexion verrouillé".to_string())? = Some(client);
                Err(m)
            }
            Err(e) => Err(e.to_string()),
        }
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command(async)]
pub fn garmin_connecte() -> Result<bool, String> {
    Ok(jetons_garmin()?.is_some())
}

/// Oublie la connexion Garmin : efface le jeton du trousseau et la photo de profil.
#[tauri::command]
pub async fn garmin_deconnecter(app: AppHandle) -> Result<(), String> {
    *GARMIN_EN_ATTENTE.lock().map_err(|_| "état de connexion verrouillé".to_string())? = None;
    secrets::supprimer("garmin-oauth1-token")?;
    secrets::supprimer("garmin-oauth1-secret")?;
    avec_base(app, garmin::effacer_photo).await
}

/// Lit Garmin avec le jeton du trousseau : profil (prénom), activités, tours, santé du jour. `complet` : tout l'historique ; sinon les 20 dernières activités.
#[tauri::command]
pub async fn garmin_synchroniser(app: AppHandle, complet: bool) -> Result<garmin::Bilan, String> {
    let annule = GARMIN_ANNULER.jeton();
    let jetons = jetons_garmin()?.ok_or("Garmin n'est pas connecté : connecte-toi depuis Profil")?;
    let a = app.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let _occupe = OccupeGarmin::prendre()?;
        let mut client = client_garmin(Some(jetons))?;
        let base = a.state::<Base>();
        let evenements = a.clone();
        let bilan = garmin::synchroniser(
            &mut client,
            complet,
            garmin::PAUSE_ENTRE_APPELS,
            &annule,
            |f| {
                let g = verrou(base.inner())?;
                f(&g)
            },
            |etape, fait, total| {
                let _ = evenements.emit("garmin-progression", ProgressionGarmin { etape: etape.to_string(), fait: fait as u64, total: total as u64 });
            },
        );
        garder_cle(&client);
        bilan
    })
    .await
    .map_err(|e| e.to_string())?
}

/// La demande de parcours en cours (son jeton) : une nouvelle demande remplace la précédente.
static PARCOURS_EN_COURS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

#[derive(Clone, serde::Serialize)]
pub struct Parcours {
    id: i64,
    points: garmin::Points,
}

/// Les parcours GPS de ces séances, donnés un à un par l'événement `garmin-parcours` : la base d'abord, puis Garmin pour ceux qui manquent.
#[tauri::command]
pub async fn garmin_parcours(app: AppHandle, ids: Vec<i64>, jeton: u64) -> Result<(), String> {
    use std::sync::atomic::Ordering;
    PARCOURS_EN_COURS.store(jeton, Ordering::SeqCst);
    tauri::async_runtime::spawn_blocking(move || {
        let base = app.state::<Base>();
        let evenements = app.clone();
        let abandonne = || PARCOURS_EN_COURS.load(Ordering::SeqCst) != jeton;
        let lire = |client: Option<&mut garmin_api::Client>, annule: &dyn Fn() -> bool| {
            garmin::parcours(
                client,
                &ids,
                garmin::PAUSE_ENTRE_APPELS,
                annule,
                |f| {
                    let g = verrou(base.inner())?;
                    f(&g)
                },
                |id, points| {
                    let _ = evenements.emit("garmin-parcours", Parcours { id, points });
                },
            )
        };
        // Ceux de la base tout de suite, même pendant une synchronisation ; Garmin seulement avec le verrou.
        lire(None, &abandonne)?;
        let Some(jetons) = jetons_garmin()? else { return Ok(()) };
        let Some(_occupe) = OccupeGarmin::pour_parcours(&abandonne) else { return Ok(()) };
        let mut client = client_garmin(Some(jetons))?;
        let prie = || *usage_garmin() == UsageGarmin::ParcoursPrie;
        lire(Some(&mut client), &|| abandonne() || prie())?;
        if prie() && !abandonne() {
            return Err("interrompus par la lecture de Garmin, reviens après".to_string());
        }
        Ok(())
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub fn garmin_parcours_annuler(jeton: u64) {
    use std::sync::atomic::Ordering;
    let _ = PARCOURS_EN_COURS.compare_exchange(jeton, 0, Ordering::SeqCst, Ordering::SeqCst);
}

#[tauri::command]
pub fn garmin_annuler() {
    GARMIN_ANNULER.annuler();
}
