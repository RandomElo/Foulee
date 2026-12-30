//! Tout le SQL que l'interface déclenche : elle n'envoie que des commandes métier, jamais de requête.
//! Les constantes sont aussi relues par les tests du dépôt TS, qui les rejouent contre le schéma réel.

use crate::base::{executer, selectionner};
use rusqlite::Connection;
use serde_json::{Map, Value};

pub const LIRE_SEANCES: &str = "SELECT * FROM activities ORDER BY start_local, id";
pub const LIRE_TOURS: &str = "SELECT * FROM laps ORDER BY activity_id, idx";
pub const LIRE_ROLES: &str = "SELECT activity_id, idx, role FROM lap_roles";
pub const LIRE_JOURS: &str = "SELECT * FROM daily ORDER BY date";
pub const LIRE_RESSENTIS: &str = "SELECT * FROM feelings";
pub const LIRE_NOLIO: &str = "SELECT * FROM nolio_evenements ORDER BY date, heure, id";
pub const LIRE_STRAVA: &str = "SELECT * FROM strava_activites ORDER BY debut_local, id";
pub const ROLE_RETIRER: &str = "DELETE FROM lap_roles WHERE activity_id = ? AND idx = ?";
pub const ROLE_DEFINIR: &str =
    "INSERT INTO lap_roles (activity_id, idx, role) VALUES (?, ?, ?) ON CONFLICT (activity_id, idx) DO UPDATE SET role = excluded.role";
pub const ROLES_EFFACER: &str = "DELETE FROM lap_roles WHERE activity_id = ?";
pub const CATEGORIE_DEFINIR: &str = "UPDATE activities SET manual_category = ? WHERE id = ?";
pub const RESSENTI_ENREGISTRER: &str = "INSERT INTO feelings (activity_id, rpe, legs, pain, note, answered_at) VALUES (?,?,?,?,?,?) ON CONFLICT (activity_id) DO UPDATE SET rpe = excluded.rpe, legs = excluded.legs, pain = excluded.pain, note = excluded.note, answered_at = excluded.answered_at";
pub const REGLAGE_LIRE: &str = "SELECT valeur FROM reglages WHERE cle = ?";
pub const REGLAGE_ECRIRE: &str = "INSERT INTO reglages (cle, valeur) VALUES (?, ?) ON CONFLICT (cle) DO UPDATE SET valeur = excluded.valeur";
pub const ETAT_GARMIN: &str = "SELECT count(*) AS n, max(start_local) AS dernier FROM activities WHERE source = 'garmin'";
pub const ETAT_NOLIO: &str = "SELECT count(*) AS n, max(lu_le) AS dernier FROM nolio_evenements";
pub const ETAT_STRAVA: &str = "SELECT count(*) AS n, max(lu_le) AS dernier FROM strava_activites";
pub const DEMO_SEANCE: &str = "INSERT OR IGNORE INTO activities (id, source, external_id, start_local, type, distance, duration, avg_speed, avg_hr, max_hr, training_load, name, elevation, manual_category, trimp) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
pub const DEMO_TOUR: &str = "INSERT OR IGNORE INTO laps (activity_id, idx, distance, duration, avg_speed, avg_hr, max_hr, elevation_gain, intensity_type, step_index) VALUES (?,?,?,?,?,?,?,?,?,?)";
pub const DEMO_JOUR: &str =
    "INSERT OR IGNORE INTO daily (date, resting_hr, avg_stress, body_battery_high, sleep_seconds, sleep_score, hrv_night, steps) VALUES (?,?,?,?,?,?,?,?)";
pub const DEMO_RESSENTI: &str = "INSERT OR IGNORE INTO feelings (activity_id, rpe, legs, pain, note, answered_at) VALUES (?,?,?,?,?,?)";

/// Toutes les tables du schéma, les tables enfants d'abord : « Tout effacer » les vide (un test vérifie qu'aucune n'est oubliée).
pub const TABLES_A_VIDER: &[&str] = &["lap_roles", "laps", "feelings", "traces", "daily", "nolio_evenements", "strava_activites", "activities", "reglages"];

type Lignes = Vec<Map<String, Value>>;

#[derive(serde::Serialize)]
pub struct Donnees {
    activities: Lignes,
    laps: Lignes,
    roles: Lignes,
    daily: Lignes,
    feelings: Lignes,
    nolio: Lignes,
    strava: Lignes,
}

pub fn charger(c: &Connection) -> Result<Donnees, String> {
    let lire = |sql| selectionner(c, sql, &[]);
    Ok(Donnees {
        activities: lire(LIRE_SEANCES)?,
        laps: lire(LIRE_TOURS)?,
        roles: lire(LIRE_ROLES)?,
        daily: lire(LIRE_JOURS)?,
        feelings: lire(LIRE_RESSENTIS)?,
        nolio: lire(LIRE_NOLIO)?,
        strava: lire(LIRE_STRAVA)?,
    })
}

pub fn definir_role(c: &Connection, seance: i64, idx: i64, role: Option<&str>) -> Result<(), String> {
    match role {
        None => executer(c, ROLE_RETIRER, &[seance.into(), idx.into()]),
        Some(r) => executer(c, ROLE_DEFINIR, &[seance.into(), idx.into(), r.into()]),
    }
    .map(drop)
}

pub fn effacer_roles(c: &Connection, seance: i64) -> Result<(), String> {
    executer(c, ROLES_EFFACER, &[seance.into()]).map(drop)
}

pub fn definir_categorie(c: &Connection, seance: i64, categorie: Option<&str>) -> Result<(), String> {
    executer(c, CATEGORIE_DEFINIR, &[categorie.into(), seance.into()]).map(drop)
}

/// Le ressenti d'une séance, tel que l'interface le saisit.
#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Ressenti {
    activity_id: i64,
    rpe: Option<i64>,
    legs: Option<i64>,
    pain: Option<i64>,
    note: String,
    answered_at: String,
}

pub fn enregistrer_ressenti(c: &Connection, r: &Ressenti) -> Result<(), String> {
    executer(
        c,
        RESSENTI_ENREGISTRER,
        &[r.activity_id.into(), r.rpe.into(), r.legs.into(), r.pain.into(), r.note.as_str().into(), r.answered_at.as_str().into()],
    )
    .map(drop)
}

pub fn lire_reglage(c: &Connection, cle: &str) -> Result<Option<String>, String> {
    Ok(selectionner(c, REGLAGE_LIRE, &[cle.into()])?.first().and_then(|l| l["valeur"].as_str().map(String::from)))
}

pub fn ecrire_reglage(c: &Connection, cle: &str, valeur: &str) -> Result<(), String> {
    executer(c, REGLAGE_ECRIRE, &[cle.into(), valeur.into()]).map(drop)
}

/// Nombre de lignes et dernière date connue d'une source.
pub fn etat_source(c: &Connection, source: &str) -> Result<Map<String, Value>, String> {
    let sql = match source {
        "garmin" => ETAT_GARMIN,
        "nolio" => ETAT_NOLIO,
        "strava" => ETAT_STRAVA,
        _ => return Err(format!("source inconnue : {source}")),
    };
    Ok(selectionner(c, sql, &[])?.into_iter().next().unwrap_or_default())
}

pub fn tout_effacer(c: &Connection) -> Result<(), String> {
    let tx = c.unchecked_transaction().map_err(|e| e.to_string())?;
    for t in TABLES_A_VIDER {
        tx.execute(&format!("DELETE FROM {t}"), []).map_err(|e| e.to_string())?;
    }
    tx.commit().map_err(|e| e.to_string())
}

/// Le jeu de démonstration : des valeurs dans l'ordre des colonnes des requêtes DEMO_*.
#[derive(serde::Deserialize)]
pub struct Demo {
    seances: Vec<Vec<Value>>,
    tours: Vec<Vec<Value>>,
    jours: Vec<Vec<Value>>,
    ressentis: Vec<Vec<Value>>,
}

pub fn charger_demo(c: &Connection, demo: &Demo) -> Result<(), String> {
    let tx = c.unchecked_transaction().map_err(|e| e.to_string())?;
    for (sql, lignes) in [(DEMO_SEANCE, &demo.seances), (DEMO_TOUR, &demo.tours), (DEMO_JOUR, &demo.jours), (DEMO_RESSENTI, &demo.ressentis)] {
        for l in lignes {
            executer(&tx, sql, l)?;
        }
    }
    tx.commit().map_err(|e| e.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn base() -> Connection {
        let c = Connection::open_in_memory().unwrap();
        c.pragma_update(None, "foreign_keys", "ON").unwrap();
        for m in crate::base::MIGRATIONS {
            c.execute_batch(m).unwrap();
        }
        c
    }

    #[test]
    fn tout_effacer_couvre_toutes_les_tables_du_schema() {
        let c = base();
        let tables = selectionner(&c, "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'", &[]).unwrap();
        for t in &tables {
            assert!(TABLES_A_VIDER.contains(&t["name"].as_str().unwrap()), "{} n'est pas dans TABLES_A_VIDER", t["name"]);
        }
        tout_effacer(&c).unwrap();
    }

    #[test]
    fn les_commandes_ecrivent_et_relisent() {
        let c = base();
        c.execute("INSERT INTO activities (id, source, external_id, start_local, type) VALUES (1, 'garmin', '1', '2026-11-01T08:00:00', 'running')", [])
            .unwrap();
        definir_role(&c, 1, 0, Some("WORK")).unwrap();
        assert!(definir_role(&c, 1, 1, Some("AUTRE CHOSE")).is_err(), "rôle refusé par le schéma");
        assert_eq!(charger(&c).unwrap().roles.len(), 1);
        definir_role(&c, 1, 0, None).unwrap();
        definir_categorie(&c, 1, Some("competition")).unwrap();
        assert_eq!(charger(&c).unwrap().activities[0]["manual_category"], "competition");
        ecrire_reglage(&c, "theme", "a").unwrap();
        ecrire_reglage(&c, "theme", "b").unwrap();
        assert_eq!(lire_reglage(&c, "theme").unwrap().as_deref(), Some("b"));
        assert_eq!(lire_reglage(&c, "absent").unwrap(), None);
        assert_eq!(etat_source(&c, "garmin").unwrap()["n"], 1);
        assert!(etat_source(&c, "autre").is_err());
    }
}
