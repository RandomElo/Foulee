//! Dates « AAAA-MM-JJ » (algorithmes de Howard Hinnant) : partagées par les trois sources et le serveur MCP.

pub fn jours_depuis_epoque(a: i64, m: i64, j: i64) -> i64 {
    let a = if m <= 2 { a - 1 } else { a };
    let ere = a.div_euclid(400);
    let aj = a - ere * 400;
    let mp = (m + 9) % 12;
    let jda = (153 * mp + 2) / 5 + j - 1;
    let jdp = aj * 365 + aj / 4 - aj / 100 + jda;
    ere * 146097 + jdp - 719468
}

pub fn date_depuis_jours(z: i64) -> String {
    let z = z + 719468;
    let ere = z.div_euclid(146097);
    let jde = z - ere * 146097;
    let ae = (jde - jde / 1460 + jde / 36524 - jde / 146096) / 365;
    let a = ae + ere * 400;
    let jda = jde - (365 * ae + ae / 4 - ae / 100);
    let mp = (5 * jda + 2) / 153;
    let j = jda - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    format!("{:04}-{:02}-{:02}", if m <= 2 { a + 1 } else { a }, m, j)
}

/// « AAAA-MM-JJ » valide (jour réel du calendrier) → jours depuis 1970.
pub fn jour_de(date: &str) -> Result<i64, String> {
    let b = date.as_bytes();
    let ok = b.len() == 10 && b[4] == b'-' && b[7] == b'-' && b.iter().enumerate().all(|(i, c)| i == 4 || i == 7 || c.is_ascii_digit());
    if !ok {
        return Err(format!("date invalide : {date}"));
    }
    let (a, m, j): (i64, i64, i64) = (date[0..4].parse().unwrap(), date[5..7].parse().unwrap(), date[8..10].parse().unwrap());
    let n = jours_depuis_epoque(a, m, j);
    if !(1..=12).contains(&m) || date_depuis_jours(n) != date {
        return Err(format!("date invalide : {date}"));
    }
    Ok(n)
}

/// Le jour d'aujourd'hui à l'heure de l'ordinateur (en UTC, ce serait encore la veille entre minuit et 2 h à Paris).
pub fn aujourd_hui() -> String {
    chrono::Local::now().format("%Y-%m-%d").to_string()
}

pub fn decaler(date: &str, jours: i64) -> Result<String, String> {
    Ok(date_depuis_jours(jour_de(date)? + jours))
}
