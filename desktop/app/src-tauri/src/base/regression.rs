//! Tests anti-régression de la base : montée depuis chaque version, types échangés avec le webview, lecture seule.
use super::*;

const CLE: &str = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";

fn chemin(nom: &str) -> std::path::PathBuf {
    let p = std::env::temp_dir().join(format!("foulee-regression-{}-{nom}.db", std::process::id()));
    let _ = std::fs::remove_file(&p);
    p
}

#[test]
fn chaque_version_publiee_monte_a_la_derniere_sans_perdre_les_donnees() {
    for version in 1..MIGRATIONS.len() {
        let p = chemin(&format!("v{version}"));
        {
            let c = Connection::open(&p).unwrap();
            c.pragma_update(None, "key", format!("x'{CLE}'")).unwrap();
            for m in &MIGRATIONS[..version] {
                c.execute_batch(m).unwrap();
            }
            c.pragma_update(None, "user_version", version as i64).unwrap();
            c.execute("INSERT INTO reglages (cle, valeur) VALUES ('garde', 'oui')", []).unwrap();
            if version >= 2 {
                c.execute("INSERT INTO activities (source, external_id, start_local, type, manual_category) VALUES ('garmin', '1', '2026-11-01T08:00:00', 'running', 'long')", []).unwrap();
            }
        }
        let c = ouvrir(&p, CLE).unwrap();
        let v: i64 = c.query_row("PRAGMA user_version", [], |r| r.get(0)).unwrap();
        assert_eq!(v as usize, MIGRATIONS.len(), "depuis {version}");
        assert_eq!(selectionner(&c, "SELECT valeur FROM reglages", &[]).unwrap()[0]["valeur"], "oui");
        if version >= 2 {
            assert_eq!(selectionner(&c, "SELECT manual_category FROM activities", &[]).unwrap()[0]["manual_category"], "long");
        }
        let _ = std::fs::remove_file(&p);
    }
}

#[test]
fn le_schema_final_a_les_tables_et_colonnes_attendues() {
    let p = chemin("schema");
    let c = ouvrir(&p, CLE).unwrap();
    let noms: Vec<String> = selectionner(&c, "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name", &[])
        .unwrap()
        .iter()
        .map(|r| r["name"].as_str().unwrap().to_string())
        .collect();
    assert_eq!(noms, ["activities", "daily", "feelings", "lap_roles", "laps", "nolio_evenements", "reglages", "strava_activites", "traces"]);
    let colonnes: Vec<String> =
        selectionner(&c, "SELECT name FROM pragma_table_info('activities')", &[]).unwrap().iter().map(|r| r["name"].as_str().unwrap().to_string()).collect();
    assert_eq!(
        colonnes,
        [
            "id",
            "source",
            "external_id",
            "start_local",
            "type",
            "distance",
            "duration",
            "avg_speed",
            "avg_hr",
            "max_hr",
            "training_load",
            "name",
            "elevation",
            "manual_category",
            "trimp",
            "min_temperature",
            "aerobic_te",
            "hr_zones"
        ]
    );
    let _ = std::fs::remove_file(&p);
}

#[test]
fn les_types_du_webview_font_l_aller_retour() {
    let c = Connection::open_in_memory().unwrap();
    let lu = selectionner(
        &c,
        "SELECT ?1 AS n, ?2 AS b, ?3 AS i, ?4 AS r, ?5 AS t",
        &[Json::Null, Json::from(true), Json::from(9_000_000_000_i64), Json::from(1.5), Json::from("é'\"")],
    )
    .unwrap();
    assert_eq!(Json::Object(lu[0].clone()), serde_json::json!({ "n": null, "b": 1, "i": 9_000_000_000_i64, "r": 1.5, "t": "é'\"" }));
    assert!(selectionner(&c, "SELECT ?1", &[serde_json::json!([1])]).is_err());
    assert!(selectionner(&c, "SELECT x'00'", &[]).is_err());
    assert!(executer(&c, "SELEC", &[]).is_err());
}

#[test]
fn un_lot_en_echec_cite_la_requete() {
    let c = Connection::open_in_memory().unwrap();
    let e = executer_lot(&c, &[("INSERT INTO absente VALUES (1)".into(), vec![])]).unwrap_err();
    assert!(e.contains("INSERT INTO absente"), "{e}");
}

#[test]
fn la_lecture_seule_ne_peut_rien_ecrire_ni_creer() {
    let p = chemin("lecture");
    assert!(ouvrir_lecture(&p, CLE).is_err());
    assert!(!p.exists());
    ouvrir(&p, CLE).unwrap();
    let c = ouvrir_lecture(&p, CLE).unwrap();
    assert!(executer(&c, "INSERT INTO reglages (cle, valeur) VALUES ('a', 'b')", &[]).is_err());
    assert!(ouvrir_lecture(&p, "courte").is_err());
    let _ = std::fs::remove_file(&p);
}
