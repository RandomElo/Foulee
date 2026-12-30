//! Lecture des nombres des réponses JSON.

use serde_json::Value;

/// Un nombre fini, et rien d'autre (Garmin, Strava).
pub fn nombre(v: &Value) -> Option<f64> {
    v.as_f64().filter(|x| x.is_finite())
}

/// Aussi les nombres écrits en texte, virgule comprise (Nolio).
pub fn nombre_souple(v: &Value) -> Option<f64> {
    match v {
        Value::Number(n) => n.as_f64(),
        Value::String(s) => {
            let t = s.trim().replace(',', ".");
            if t.is_empty() { None } else { t.parse().ok() }
        }
        _ => None,
    }
    .filter(|x| x.is_finite())
}
