//! Tests anti-régression : mêmes réponses Garmin que les tests Kotlin (shared/fixtures/garmin.json).
use super::*;

fn base() -> Connection {
    let c = Connection::open_in_memory().unwrap();
    c.pragma_update(None, "foreign_keys", "ON").unwrap();
    for m in crate::base::MIGRATIONS {
        c.execute_batch(m).unwrap();
    }
    c
}

fn fixture() -> Value {
    serde_json::from_str(include_str!("../../../../../shared/fixtures/garmin.json")).unwrap()
}

fn activites() -> Vec<Activite> {
    fixture()["activities"].as_array().unwrap().iter().map(|a| activite_depuis(&activite_brute(a)).unwrap()).collect()
}

#[test]
fn les_activites_partagees_sont_rangees_comme_sur_le_telephone() {
    let c = base();
    assert_eq!(enregistrer_activites(&c, &activites()).unwrap(), (3, 0));
    for e in fixture()["expected"].as_array().unwrap() {
        let lu = crate::base::selectionner(
            &c,
            "SELECT start_local, type, name, distance, duration, avg_speed, avg_hr, max_hr, training_load, elevation FROM activities WHERE external_id = ?1",
            &[Value::String(e["id"].to_string())],
        )
        .unwrap()
        .remove(0);
        // Le PC écrit « T » entre le jour et l'heure, le téléphone garde l'espace de Garmin.
        assert_eq!(lu["start_local"].as_str().unwrap(), e["start"].as_str().unwrap().replace(' ', "T"));
        assert_eq!((&lu["type"], &lu["name"]), (&e["type"], &e["name"]));
        for (colonne, cle) in [
            ("distance", "distance"),
            ("duration", "duration"),
            ("avg_speed", "speed"),
            ("avg_hr", "hr"),
            ("max_hr", "maxHr"),
            ("training_load", "load"),
            ("elevation", "elevation"),
        ] {
            assert_eq!(lu[colonne].as_f64(), e[cle].as_f64(), "{colonne} de {}", e["id"]);
        }
    }
    let zones: String = c.query_row("SELECT hr_zones FROM activities WHERE external_id = '9001'", [], |r| r.get(0)).unwrap();
    assert_eq!(zones, "60,1200,900,240,0");
}

#[test]
fn les_tours_et_la_sante_partages() {
    let f = fixture();
    let tours = tours_depuis(&tours_bruts(&f["splits"]));
    let attendus = f["expectedLaps"].as_array().unwrap();
    assert_eq!(tours.len(), attendus.len());
    for (t, e) in tours.iter().zip(attendus) {
        assert_eq!(
            (t.distance, t.duree, t.intensite.as_deref(), t.etape),
            (e["distance"].as_f64(), e["duration"].as_f64(), e["intensity"].as_str(), e["step"].as_i64())
        );
    }
    for cle in ["day", "dayStressNegative"] {
        let d = &f[cle];
        let j = jour_depuis(&jour_brut(d["date"].as_str().unwrap(), &d["summary"], &d["sleep"], &d["hrv"])).unwrap().unwrap();
        let e = &d["expected"];
        assert_eq!((j.fc_repos, j.stress, j.vfc), (e["restingHr"].as_f64(), e["stress"].as_f64(), e["hrv"].as_f64()), "{cle}");
        if cle == "day" {
            assert_eq!(
                (j.batterie, j.sommeil_s, j.score_sommeil, j.pas),
                (e["battery"].as_f64(), e["sleep"].as_f64(), e["score"].as_f64(), e["steps"].as_f64())
            );
        }
    }
}

#[test]
fn supprimer_une_seance_emporte_tours_roles_ressenti_et_trace() {
    let c = base();
    enregistrer_activites(&c, &activites()).unwrap();
    enregistrer_tours(&c, 9001, &tours_depuis(&tours_bruts(&fixture()["splits"]))).unwrap();
    c.execute_batch("INSERT INTO lap_roles VALUES (1, 0, 'WORK'); INSERT INTO feelings (activity_id, rpe, answered_at) VALUES (1, 5, 'x'); INSERT INTO traces VALUES (1, '[]'); DELETE FROM activities WHERE id = 1;").unwrap();
    for table in ["laps", "lap_roles", "feelings", "traces"] {
        let n: i64 = c.query_row(&format!("SELECT count(*) FROM {table}"), [], |r| r.get(0)).unwrap();
        assert_eq!(n, 0, "{table}");
    }
}

#[test]
fn des_tours_pour_une_activite_inconnue_sont_refuses_sans_rien_effacer() {
    let c = base();
    assert!(enregistrer_tours(&c, 123, &[]).is_err());
}

#[test]
fn une_course_sans_tours_n_est_plus_redemandee() {
    let c = base();
    enregistrer_activites(&c, &activites()).unwrap();
    enregistrer_tours(&c, 9001, &[]).unwrap();
    assert!(!sans_tours(&c, 10).unwrap().contains(&9001));
}

#[test]
fn une_course_recente_sans_tours_reste_redemandee() {
    let c = base();
    let mut a = activites();
    a.truncate(1);
    a[0].start_local = format!("{} 07:00:00", crate::dates::aujourd_hui());
    a[0].garmin_id = 4242;
    a[0].type_ = "running".into();
    a[0].distance = Some(5000.0);
    enregistrer_activites(&c, &a).unwrap();
    enregistrer_tours(&c, 4242, &[]).unwrap();
    assert!(sans_tours(&c, 10).unwrap().contains(&4242));
}
