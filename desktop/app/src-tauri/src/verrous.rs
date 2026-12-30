//! Exclusions entre les tâches : un seul téléchargement, un seul usage du navigateur piloté, un seul échange avec Garmin.
//! Les gardes rendent leur verrou à la sortie, quelle qu'elle soit.

use crate::annulation::{Annule, Generation};
use std::sync::Mutex;
use tauri::{AppHandle, Emitter};

static TELECHARGEMENT_EN_COURS: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/// Rend le verrou de téléchargement à la sortie, quelle qu'elle soit (erreur, panique, fin normale).
pub struct TelechargementPris;
impl TelechargementPris {
    pub fn prendre() -> Option<Self> {
        (!TELECHARGEMENT_EN_COURS.swap(true, std::sync::atomic::Ordering::SeqCst)).then_some(TelechargementPris)
    }
}
impl Drop for TelechargementPris {
    fn drop(&mut self) {
        TELECHARGEMENT_EN_COURS.store(false, std::sync::atomic::Ordering::SeqCst);
    }
}

// ---------- Sources lues par le navigateur piloté (Nolio, Strava) ----------

static NAV_OCCUPE: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
/// Qui utilise le navigateur en ce moment (pour dire à celui qui attend de quoi il s'agit).
static NAV_PAR: std::sync::Mutex<&'static str> = std::sync::Mutex::new("");
/// Une annulation par source : « Passer » sur Strava ne coupe pas Nolio, et inversement.
pub static NAV_ANNULER: Generation = Generation::nouvelle();
pub static STRAVA_ANNULER: Generation = Generation::nouvelle();

/// Une seule tâche du navigateur piloté à la fois (connexion ou synchronisation, Nolio ou Strava) : simple, et jamais deux fenêtres ouvertes.
pub struct OccupeNavigateur;
impl OccupeNavigateur {
    /// Prend le navigateur, en attendant son tour (10 minutes au plus) quand une autre lecture ou connexion utilise le navigateur :
    /// la demande passe juste après. À appeler hors du fil de l'interface. Une annulation demandée pendant l'attente l'arrête.
    pub fn attendre(app: &AppHandle, nom: &'static str, annuler: &dyn Annule) -> Result<Self, String> {
        use std::sync::atomic::Ordering;
        let debut = std::time::Instant::now();
        let mut signale = false;
        let resultat = loop {
            if !NAV_OCCUPE.swap(true, Ordering::SeqCst) {
                *NAV_PAR.lock().unwrap_or_else(|e| e.into_inner()) = nom;
                break Ok(OccupeNavigateur);
            }
            if !signale {
                // L'interface le dit seulement quand c'est vrai : « Nolio utilise le navigateur, Strava démarre juste après ».
                let par = *NAV_PAR.lock().unwrap_or_else(|e| e.into_inner());
                let _ = app.emit("navigateur-attente", Some(par));
                signale = true;
            }
            if annuler.load(Ordering::SeqCst) {
                break Err("annulé avant le début".to_string());
            }
            if debut.elapsed() > std::time::Duration::from_secs(600) {
                break Err("le navigateur est resté occupé trop longtemps : réessaie".to_string());
            }
            std::thread::sleep(std::time::Duration::from_millis(300));
        };
        if signale {
            let _ = app.emit("navigateur-attente", None::<&str>);
        }
        resultat
    }
}
impl Drop for OccupeNavigateur {
    fn drop(&mut self) {
        NAV_OCCUPE.store(false, std::sync::atomic::Ordering::SeqCst);
    }
}

pub static GARMIN_ANNULER: Generation = Generation::nouvelle();

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum UsageGarmin {
    Libre,
    Lecture,
    Parcours,
    /// Une lecture attend : les parcours lui laissent la place.
    ParcoursPrie,
}

/// Garmin ne passe pas par le navigateur : son propre verrou (un seul échange à la fois), qui n'empêche ni Strava ni Nolio.
static GARMIN_USAGE: Mutex<UsageGarmin> = Mutex::new(UsageGarmin::Libre);

pub fn usage_garmin() -> std::sync::MutexGuard<'static, UsageGarmin> {
    GARMIN_USAGE.lock().unwrap_or_else(|e| e.into_inner())
}

pub struct OccupeGarmin;
impl OccupeGarmin {
    /// Connexion et synchronisation : refusées si une autre est en cours ; des parcours en cours s'arrêtent pour leur laisser la place.
    /// À appeler hors du fil de l'interface.
    pub fn prendre() -> Result<Self, String> {
        let debut = std::time::Instant::now();
        loop {
            {
                let mut u = usage_garmin();
                match *u {
                    UsageGarmin::Libre => {
                        *u = UsageGarmin::Lecture;
                        return Ok(OccupeGarmin);
                    }
                    UsageGarmin::Lecture => return Err("Garmin est déjà en cours de lecture".into()),
                    UsageGarmin::Parcours | UsageGarmin::ParcoursPrie => *u = UsageGarmin::ParcoursPrie,
                }
            }
            if debut.elapsed() > std::time::Duration::from_secs(40) {
                return Err("Garmin est resté occupé trop longtemps : réessaie".into());
            }
            std::thread::sleep(std::time::Duration::from_millis(100));
        }
    }

    /// Les parcours attendent leur tour ; None si la demande est abandonnée entre-temps.
    pub fn pour_parcours(abandonne: &dyn Fn() -> bool) -> Option<Self> {
        loop {
            if abandonne() {
                return None;
            }
            {
                let mut u = usage_garmin();
                if *u == UsageGarmin::Libre {
                    *u = UsageGarmin::Parcours;
                    return Some(OccupeGarmin);
                }
            }
            std::thread::sleep(std::time::Duration::from_millis(100));
        }
    }
}
impl Drop for OccupeGarmin {
    fn drop(&mut self) {
        *usage_garmin() = UsageGarmin::Libre;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn le_verrou_de_telechargement_est_libere_apres_une_sortie_anticipee() {
        fn echoue() -> Result<(), String> {
            let _pris = TelechargementPris::prendre().ok_or("occupé")?;
            assert!(TelechargementPris::prendre().is_none(), "un seul à la fois");
            Err("panne".into())
        }
        assert_eq!(echoue().unwrap_err(), "panne");
        assert!(TelechargementPris::prendre().is_some());
    }

    #[test]
    fn garmin_n_a_qu_un_echange_a_la_fois_et_les_parcours_laissent_la_place() {
        let lecture = OccupeGarmin::prendre().unwrap();
        assert!(OccupeGarmin::prendre().is_err());
        assert!(OccupeGarmin::pour_parcours(&|| true).is_none(), "abandonnés pendant l'attente");
        drop(lecture);
        let parcours = OccupeGarmin::pour_parcours(&|| false).unwrap();
        let attente = std::thread::spawn(|| OccupeGarmin::prendre().map(drop));
        while *usage_garmin() != UsageGarmin::ParcoursPrie {
            std::thread::sleep(std::time::Duration::from_millis(10));
        }
        drop(parcours);
        attente.join().unwrap().unwrap();
        assert_eq!(*usage_garmin(), UsageGarmin::Libre);
    }
}
