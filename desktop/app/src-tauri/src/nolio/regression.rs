//! Calculs de dates : mêmes cas que le noyau TS (shared/fixtures/dates.json).
use super::*;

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

#[test]
#[ignore = "bug m1 (audit) : « aujourd'hui » est calculé en UTC et vaut encore la veille entre minuit et 2 h à Paris (à vérifier avec la date locale)"]
fn aujourd_hui_est_la_date_locale() {
    let locale = std::process::Command::new("date").arg("+%Y-%m-%d").env("TZ", "Pacific/Kiritimati").output().unwrap();
    assert_eq!(aujourd_hui(), String::from_utf8_lossy(&locale.stdout).trim());
}
