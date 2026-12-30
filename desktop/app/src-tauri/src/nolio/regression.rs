//! Calculs de dates : mêmes cas que le noyau TS (shared/fixtures/dates.json).
use super::*;
use crate::dates::{aujourd_hui, decaler};

#[test]
fn decaler_et_compter_les_jours_comme_le_noyau() {
    let f: Value = serde_json::from_str(include_str!("../../../../../shared/fixtures/dates.json")).unwrap();
    for c in f["add"].as_array().unwrap() {
        assert_eq!(decaler(c[0].as_str().unwrap(), c[1].as_i64().unwrap()).unwrap(), c[2].as_str().unwrap(), "{c}");
    }
    for c in f["between"].as_array().unwrap() {
        assert_eq!(jour_de(c[1].as_str().unwrap()).unwrap() - jour_de(c[0].as_str().unwrap()).unwrap(), c[2].as_i64().unwrap(), "{c}");
    }
}

/// Le fuseau est celui du processus : on relance ce binaire de test sous un fuseau à +14 h, où l'UTC se trompe la plupart du temps.
#[cfg(unix)]
#[test]
fn aujourd_hui_est_la_date_locale() {
    const ENFANT: &str = "FOULEE_TEST_DATE_LOCALE";
    if std::env::var_os(ENFANT).is_some() {
        println!("jour={}", aujourd_hui());
        return;
    }
    let fuseau = "Pacific/Kiritimati";
    let moi = std::process::Command::new(std::env::current_exe().unwrap())
        .args(["aujourd_hui_est_la_date_locale", "--nocapture"])
        .env(ENFANT, "1")
        .env("TZ", fuseau)
        .output()
        .unwrap();
    let date = std::process::Command::new("date").arg("+%Y-%m-%d").env("TZ", fuseau).output().unwrap();
    let attendu = format!("jour={}", String::from_utf8_lossy(&date.stdout).trim());
    assert!(String::from_utf8_lossy(&moi.stdout).contains(&attendu), "{attendu} absent de {}", String::from_utf8_lossy(&moi.stdout));
}
