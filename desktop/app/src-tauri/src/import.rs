//! Reprise unique des types de séance choisis à la main sur le téléphone, depuis une copie de sa base (non chiffrée).
use rusqlite::{Connection, OpenFlags};
use std::path::Path;

/// Copie `manual_category` des activités du téléphone sur les activités Garmin du PC (l'identifiant du téléphone est celui de Garmin).
/// Un choix déjà fait sur le PC est gardé. Rend le nombre de séances classées.
pub fn classements(pc: &Connection, telephone: &Path) -> Result<usize, String> {
    let tel = Connection::open_with_flags(telephone, OpenFlags::SQLITE_OPEN_READ_ONLY).map_err(|e| format!("base du téléphone : {e}"))?;
    let mut lecture =
        tel.prepare("SELECT id, manual_category FROM activities WHERE manual_category IS NOT NULL").map_err(|e| format!("base du téléphone : {e}"))?;
    let choix = lecture
        .query_map([], |r| Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?)))
        .and_then(|l| l.collect::<Result<Vec<_>, _>>())
        .map_err(|e| format!("base du téléphone : {e}"))?;
    let transaction = pc.unchecked_transaction().map_err(|e| e.to_string())?;
    let mut faits = 0;
    for (id, categorie) in choix {
        faits += transaction
            .execute(
                "UPDATE activities SET manual_category = ?1 WHERE source = 'garmin' AND external_id = ?2 AND manual_category IS NULL",
                (&categorie, id.to_string()),
            )
            .map_err(|e| e.to_string())?;
    }
    transaction.commit().map_err(|e| e.to_string())?;
    Ok(faits)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reprend_les_choix_sans_ecraser_ceux_du_pc() {
        let dossier = std::env::temp_dir().join(format!("foulee-import-{}", std::process::id()));
        std::fs::create_dir_all(&dossier).unwrap();
        let chemin = dossier.join("tel.db");
        let _ = std::fs::remove_file(&chemin);
        let tel = Connection::open(&chemin).unwrap();
        tel.execute_batch("CREATE TABLE activities (id INTEGER PRIMARY KEY, manual_category TEXT); INSERT INTO activities VALUES (1,'competition'), (2,'interval'), (3,NULL), (4,'long');").unwrap();
        drop(tel);
        let pc = Connection::open_in_memory().unwrap();
        pc.execute_batch("CREATE TABLE activities (source TEXT, external_id TEXT, manual_category TEXT); INSERT INTO activities VALUES ('garmin','1',NULL), ('garmin','2','easy'), ('garmin','3',NULL), ('strava','4',NULL);").unwrap();
        assert_eq!(classements(&pc, &chemin).unwrap(), 1);
        let lu: Vec<Option<String>> = pc
            .prepare("SELECT manual_category FROM activities ORDER BY external_id")
            .unwrap()
            .query_map([], |r| r.get(0))
            .unwrap()
            .map(Result::unwrap)
            .collect();
        assert_eq!(lu, [Some("competition".into()), Some("easy".into()), None, None]);
        std::fs::remove_file(&chemin).unwrap();
    }
}
