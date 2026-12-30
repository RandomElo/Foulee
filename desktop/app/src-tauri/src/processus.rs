//! Aucun navigateur piloté ne doit survivre à l'appli : registre des navigateurs lancés (fermés à la sortie, tués si leur session est
//! abandonnée), et reprise d'un profil resté verrouillé par un Chrome orphelin d'un lancement précédent (plantage, session coupée).
//!
//! Règle : un processus qui n'est pas un enfant à nous n'est arrêté que si le verrou du profil le désigne, sur cette machine, et que sa
//! ligne de commande porte exactement notre `--user-data-dir` et un `--remote-debugging-port`. Vérifié de nouveau avant SIGKILL.
//!
//! Windows et macOS : rien ne rattrape un plantage de l'appli. À faire avec le portage : sous Windows un « job object »
//! (KILL_ON_JOB_CLOSE) et le verrou `lockfile` du profil ; sous macOS `SingletonLock` existe, mais il n'y a pas de `/proc` pour lire la
//! ligne de commande, donc aucun processus étranger n'y est arrêté.

// Hors unix, la reprise du verrou n'existe pas encore : seuls les tests lisent ces fonctions.
#![cfg_attr(not(unix), allow(dead_code))]

use std::ffi::OsString;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, ExitStatus};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{Duration, Instant};

/// Temps laissé à un navigateur pour s'arrêter (et écrire ses cookies) avant d'être tué.
pub const GRACE: Duration = Duration::from_secs(3);

fn prendre<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

// ---------- Registre des navigateurs lancés par l'appli ----------

type Enfant = Arc<Mutex<Child>>;

struct Etat {
    ferme: bool,
    vivants: Vec<(Enfant, PathBuf)>,
}

pub struct Registre(Mutex<Etat>);

pub static NAVIGATEURS: Registre = Registre::nouveau();

fn vit(e: &Enfant) -> bool {
    matches!(prendre(e).try_wait(), Ok(None))
}

fn tuer(e: &Enfant) {
    let mut c = prendre(e);
    let _ = c.kill();
    let _ = c.wait();
}

/// Demande d'arrêt propre. Tant que l'enfant n'a pas été attendu, son PID ne peut pas être réattribué.
fn terminer(e: &Enfant) {
    let mut c = prendre(e);
    if matches!(c.try_wait(), Ok(None)) {
        #[cfg(unix)]
        // SAFETY : `kill` ne touche à aucune mémoire ; le PID est celui de notre enfant, pas encore attendu.
        unsafe {
            libc::kill(c.id() as libc::pid_t, libc::SIGTERM);
        }
        #[cfg(not(unix))]
        let _ = c.kill();
    }
}

impl Registre {
    pub const fn nouveau() -> Self {
        Registre(Mutex::new(Etat { ferme: false, vivants: Vec::new() }))
    }

    /// Lance et inscrit d'un seul tenant : une fermeture ne peut pas passer entre les deux. Refusé une fois l'appli en train de se fermer.
    pub fn lancer(&'static self, commande: &mut Command, profil: &Path) -> Result<Navigateur, String> {
        let mut etat = prendre(&self.0);
        if etat.ferme {
            return Err("Foulée se ferme : le navigateur n'est pas lancé".into());
        }
        let enfant = Arc::new(Mutex::new(commande.spawn().map_err(|e| format!("lancement du navigateur impossible : {e}"))?));
        etat.vivants.push((enfant.clone(), profil.to_path_buf()));
        Ok(Navigateur { enfant, registre: self })
    }

    /// Un navigateur à nous tourne-t-il encore sur ce profil ? Il ne doit pas être pris pour un orphelin.
    pub fn occupe(&self, profil: &Path) -> bool {
        prendre(&self.0).vivants.iter().any(|(e, p)| p == profil && vit(e))
    }

    /// Ferme tout et n'autorise plus aucun lancement : à appeler seulement quand l'appli quitte.
    pub fn fermer_tout(&self) {
        let enfants: Vec<Enfant> = {
            let mut etat = prendre(&self.0);
            etat.ferme = true;
            etat.vivants.iter().map(|(e, _)| e.clone()).collect()
        };
        enfants.iter().for_each(terminer);
        let debut = Instant::now();
        while debut.elapsed() < GRACE && enfants.iter().any(vit) {
            std::thread::sleep(Duration::from_millis(50));
        }
        enfants.iter().for_each(tuer);
    }
}

/// Un navigateur lancé : tué s'il vit encore quand on l'abandonne.
pub struct Navigateur {
    enfant: Enfant,
    registre: &'static Registre,
}

impl Navigateur {
    #[cfg(test)]
    pub fn id(&self) -> u32 {
        prendre(&self.enfant).id()
    }

    /// Le code de sortie s'il s'est arrêté.
    pub fn fini(&self) -> Option<ExitStatus> {
        prendre(&self.enfant).try_wait().ok().flatten()
    }
}

impl Drop for Navigateur {
    fn drop(&mut self) {
        tuer(&self.enfant);
        prendre(&self.registre.0).vivants.retain(|(e, _)| !Arc::ptr_eq(e, &self.enfant));
    }
}

// ---------- Environnement ----------

/// Les changements à faire pour qu'un programme lancé ne dépende plus du montage de l'AppImage (bibliothèques, modules GTK…) :
/// chaque variable qui y renvoie est raccourcie, ou retirée (`None`) s'il n'en reste rien.
fn sans_montage(variables: impl Iterator<Item = (OsString, OsString)>, montage: &str) -> Vec<(OsString, Option<String>)> {
    let racine = montage.trim_end_matches('/');
    if racine.is_empty() {
        return Vec::new();
    }
    let dedans = |s: &str| s.strip_prefix(racine).is_some_and(|r| r.is_empty() || r.starts_with('/'));
    variables
        .filter_map(|(nom, valeur)| {
            let v = valeur.to_str()?;
            if !v.split(':').any(dedans) {
                return None;
            }
            let reste = v.split(':').filter(|s| !s.is_empty() && !dedans(s)).collect::<Vec<_>>().join(":");
            Some((nom, (!reste.is_empty()).then_some(reste)))
        })
        .collect()
}

pub fn quitter_l_appimage(commande: &mut Command) {
    let Some(montage) = std::env::var("APPDIR").ok() else { return };
    for (nom, valeur) in sans_montage(std::env::vars_os(), &montage) {
        match valeur {
            Some(v) => commande.env(nom, v),
            None => commande.env_remove(nom),
        };
    }
}

// ---------- Verrou d'un profil (`SingletonLock` -> « hôte-PID ») ----------

fn lire_cible(cible: &str) -> Option<(&str, u32)> {
    let (hote, pid) = cible.rsplit_once('-')?;
    let pid: u32 = pid.parse().ok()?;
    // 0, 1 et les valeurs négatives une fois converties désigneraient un groupe de processus ou le système.
    (!hote.is_empty() && pid > 1 && pid <= i32::MAX as u32).then_some((hote, pid))
}

/// `cmdline` (contenu de `/proc/PID/cmdline`) est-il le processus principal d'un Chrome piloté sur exactement ce profil ?
/// Chrome réécrit souvent sa ligne de commande en une seule chaîne séparée par des espaces : les deux formes sont lues.
fn est_notre_chrome(cmdline: &[u8], profil: &str) -> bool {
    let texte = String::from_utf8_lossy(cmdline);
    let texte = texte.trim_end_matches(['\0', ' ']);
    let attendu = format!("--user-data-dir={profil}");
    if texte.contains('\0') {
        let args: Vec<&str> = texte.split('\0').collect();
        return args.iter().any(|a| *a == attendu)
            && args.iter().any(|a| a.starts_with("--remote-debugging-port="))
            && !args.iter().any(|a| a.starts_with("--type="));
    }
    let ligne = format!("{texte} ");
    // Après le profil vient forcément une autre option ou la fin : « …/nolio » ne reconnaît pas « …/nolio 2 ».
    let profil_exact = ligne.match_indices(&format!(" {attendu} ")).any(|(i, m)| {
        let suite = &ligne[i + m.len()..];
        suite.is_empty() || suite.starts_with("--")
    });
    profil_exact && ligne.contains(" --remote-debugging-port=") && !ligne.contains(" --type=")
}

#[derive(Debug, PartialEq)]
enum Verdict {
    /// Le processus du verrou n'existe plus.
    Perime,
    /// Un Chrome à nous, resté sans parent.
    Orphelin(u32),
    /// On ne touche à rien. Message à donner si le navigateur refuse ensuite de démarrer.
    Intouchable(String),
}

fn nom_profil(profil: &Path) -> String {
    match profil.file_name().and_then(|n| n.to_str()) {
        Some("nolio") => "Nolio".into(),
        Some("strava") => "Strava".into(),
        Some(n) => n.into(),
        None => "du navigateur".into(),
    }
}

fn juger(cible: &str, hote: &str, profil: &Path, vivant: impl FnOnce(u32) -> bool, cmdline: impl FnOnce(u32) -> Option<Vec<u8>>) -> Verdict {
    let nom = nom_profil(profil);
    let Some((autre_hote, pid)) = lire_cible(cible) else {
        return Verdict::Intouchable(format!("Le verrou du profil {nom} est illisible ({cible})"));
    };
    if autre_hote != hote {
        return Verdict::Intouchable(format!("Le profil {nom} est verrouillé par un autre ordinateur ({autre_hote}, PID {pid})"));
    }
    if !vivant(pid) {
        return Verdict::Perime;
    }
    match (cmdline(pid), profil.to_str()) {
        (Some(c), Some(p)) if est_notre_chrome(&c, p) => Verdict::Orphelin(pid),
        _ => Verdict::Intouchable(format!("Le profil {nom} est utilisé par un autre Chrome (PID {pid})")),
    }
}

#[cfg(unix)]
mod systeme {
    pub fn hote() -> Option<String> {
        let mut tampon = [0u8; 256];
        // SAFETY : le tampon et sa longueur correspondent ; le dernier octet reste nul si le nom est tronqué.
        if unsafe { libc::gethostname(tampon.as_mut_ptr().cast(), tampon.len() - 1) } != 0 {
            return None;
        }
        let fin = tampon.iter().position(|&o| o == 0)?;
        String::from_utf8(tampon[..fin].to_vec()).ok()
    }

    pub fn vivant(pid: u32) -> bool {
        // Un processus terminé mais pas encore attendu (« zombie ») ne tient plus rien.
        if let Ok(stat) = std::fs::read_to_string(format!("/proc/{pid}/stat"))
            && stat.rsplit_once(')').is_some_and(|(_, r)| r.trim_start().starts_with('Z'))
        {
            return false;
        }
        // SAFETY : le signal 0 ne fait que tester l'existence.
        let r = unsafe { libc::kill(pid as libc::pid_t, 0) };
        r == 0 || std::io::Error::last_os_error().raw_os_error() == Some(libc::EPERM)
    }

    pub fn cmdline(pid: u32) -> Option<Vec<u8>> {
        std::fs::read(format!("/proc/{pid}/cmdline")).ok()
    }

    pub fn signaler(pid: u32, force: bool) {
        // SAFETY : `kill` ne touche à aucune mémoire ; l'appelant vient de vérifier à qui appartient le PID (> 1).
        unsafe {
            libc::kill(pid as libc::pid_t, if force { libc::SIGKILL } else { libc::SIGTERM });
        }
    }
}

/// Avant un lancement : arrête le Chrome orphelin qui tient ce profil et retire un verrou périmé. Rend, quand on n'a pas le droit d'y
/// toucher (ou que l'arrêt échoue), le message à donner si le navigateur ne démarre pas.
#[cfg(unix)]
pub fn reprendre_profil(profil: &Path, grace: Duration) -> Option<String> {
    let verrou = profil.join("SingletonLock");
    let cible = std::fs::read_link(&verrou).ok()?;
    let hote = systeme::hote()?;
    match juger(&cible.to_string_lossy(), &hote, profil, systeme::vivant, systeme::cmdline) {
        Verdict::Intouchable(message) => return Some(message),
        Verdict::Perime => {}
        Verdict::Orphelin(pid) => {
            let chemin = profil.to_str()?;
            // Relu à chaque fois : le PID a pu être réattribué à un autre programme entre-temps.
            let toujours_lui = || systeme::vivant(pid) && systeme::cmdline(pid).is_some_and(|c| est_notre_chrome(&c, chemin));
            // Pendant qu'il s'arrête, sa ligne de commande est déjà vide : il n'est parti qu'une fois mort (ou le PID repris par un autre).
            let pas_fini = || systeme::vivant(pid) && systeme::cmdline(pid).is_none_or(|c| c.is_empty() || est_notre_chrome(&c, chemin));
            let parti = |delai: Duration| {
                let debut = Instant::now();
                while pas_fini() {
                    if debut.elapsed() >= delai {
                        return false;
                    }
                    std::thread::sleep(Duration::from_millis(50));
                }
                true
            };
            if toujours_lui() {
                systeme::signaler(pid, false);
            }
            if !parti(grace) {
                if toujours_lui() {
                    systeme::signaler(pid, true);
                }
                if !parti(grace) {
                    return Some(format!("Le profil {} est tenu par un ancien navigateur qui ne s'arrête pas (PID {pid})", nom_profil(profil)));
                }
            }
        }
    }
    // Un autre a pu reprendre le profil pendant l'attente : son verrou est laissé en place.
    if std::fs::read_link(&verrou).is_ok_and(|c| c != cible) {
        return None;
    }
    for nom in ["SingletonLock", "SingletonSocket", "SingletonCookie"] {
        let _ = std::fs::remove_file(profil.join(nom));
    }
    None
}

#[cfg(not(unix))]
pub fn reprendre_profil(_profil: &Path, _grace: Duration) -> Option<String> {
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    const PROFIL: &str = "/home/x/.local/share/fr.foulee.desktop/navigateur/profils/nolio";

    fn args(profil: &str, sep: &str) -> Vec<u8> {
        ["/opt/google/chrome/chrome", &format!("--user-data-dir={profil}"), "--remote-debugging-port=0", "--headless=new", "about:blank"].join(sep).into_bytes()
    }

    #[test]
    fn la_cible_du_verrou_se_lit() {
        assert_eq!(lire_cible("fixe-mint-eloi-29228"), Some(("fixe-mint-eloi", 29228)));
        for faux in ["", "hote", "hote-", "-12", "hote-abc", "hote-0", "hote-1", "hote-4294967295"] {
            assert_eq!(lire_cible(faux), None, "{faux}");
        }
    }

    #[test]
    fn seul_un_chrome_pilote_sur_exactement_ce_profil_est_reconnu() {
        for sep in ["\0", " "] {
            let mut c = args(PROFIL, sep);
            c.push(0);
            assert!(est_notre_chrome(&c, PROFIL), "forme séparée par {sep:?}");
            assert!(!est_notre_chrome(&args(&format!("{PROFIL}2"), sep), PROFIL));
            assert!(!est_notre_chrome(&args(&format!("{PROFIL}/sous"), sep), PROFIL));
            assert!(!est_notre_chrome(&args(&format!("{PROFIL} bis"), sep), PROFIL));
            assert!(!est_notre_chrome(&args("/home/x/.config/google-chrome", sep), PROFIL));
            // Sans port de débogage : un Chrome ouvert à la main sur le profil.
            let sans_port = ["chrome", &format!("--user-data-dir={PROFIL}"), "about:blank"].join(sep);
            assert!(!est_notre_chrome(sans_port.as_bytes(), PROFIL));
            // Un processus fils de Chrome n'est pas celui qui tient le verrou.
            let fils = ["chrome", "--type=renderer", &format!("--user-data-dir={PROFIL}"), "--remote-debugging-port=0"].join(sep);
            assert!(!est_notre_chrome(fils.as_bytes(), PROFIL));
        }
        assert!(!est_notre_chrome(b"", PROFIL));
    }

    #[test]
    fn le_verdict_refuse_un_autre_hote_ou_une_autre_commande_et_reprend_un_pid_mort() {
        let p = Path::new(PROFIL);
        let notre = |_| Some(args(PROFIL, " "));
        assert_eq!(juger("pc-500", "pc", p, |_| true, notre), Verdict::Orphelin(500));
        assert_eq!(juger("pc-500", "pc", p, |_| false, |_| panic!("pas de lecture pour un PID mort")), Verdict::Perime);
        assert!(
            matches!(juger("ailleurs-500", "pc", p, |_| panic!("PID d'une autre machine"), notre), Verdict::Intouchable(m) if m.contains("autre ordinateur"))
        );
        let autre = juger("pc-500", "pc", p, |_| true, |_| Some(args("/autre/profil", " ")));
        assert_eq!(autre, Verdict::Intouchable("Le profil Nolio est utilisé par un autre Chrome (PID 500)".into()));
        assert!(matches!(juger("pc-500", "pc", p, |_| true, |_| None), Verdict::Intouchable(_)));
        assert!(matches!(juger("n-importe-quoi", "pc", p, |_| true, notre), Verdict::Intouchable(_)));
    }

    #[test]
    fn l_environnement_ne_renvoie_plus_au_montage_de_l_appimage() {
        let vars = [
            ("LD_LIBRARY_PATH", "/tmp/.mount_A/usr/lib:/opt/lib:"),
            ("GTK_PATH", "/tmp/.mount_A/usr/lib/gtk"),
            ("APPDIR", "/tmp/.mount_A"),
            ("HOME", "/home/x"),
            ("VOISIN", "/tmp/.mount_AB/x"),
        ];
        let r = sans_montage(vars.into_iter().map(|(n, v)| (n.into(), v.into())), "/tmp/.mount_A/");
        assert_eq!(r, vec![("LD_LIBRARY_PATH".into(), Some("/opt/lib".to_string())), ("GTK_PATH".into(), None), ("APPDIR".into(), None)]);
    }

    #[cfg(target_os = "linux")]
    mod avec_processus {
        use super::*;
        use std::io::{BufRead, BufReader};
        use std::process::Stdio;

        fn dossier(nom: &str) -> PathBuf {
            let d = std::env::temp_dir().join(format!("foulee-proc-{}-{nom}", std::process::id()));
            let _ = std::fs::remove_dir_all(&d);
            std::fs::create_dir_all(&d).unwrap();
            d
        }

        /// Un faux navigateur lancé par le test : un shell qui attend son entrée, avec les mêmes options sur sa ligne de commande.
        fn faux(profil: &Path, avant: &str) -> Command {
            let mut c = Command::new("/bin/sh");
            c.args(["-c", &format!("{avant} echo pret; read x"), "faux"])
                .arg(format!("--user-data-dir={}", profil.display()))
                .arg("--remote-debugging-port=0")
                .stdin(Stdio::piped())
                .stdout(Stdio::piped());
            c
        }

        struct Temoin(Child);
        impl Temoin {
            fn nouveau(mut c: Command) -> Self {
                let mut e = c.spawn().unwrap();
                let mut ligne = String::new();
                BufReader::new(e.stdout.take().unwrap()).read_line(&mut ligne).unwrap();
                assert_eq!(ligne.trim(), "pret");
                Temoin(e)
            }
            fn vit(&mut self) -> bool {
                matches!(self.0.try_wait(), Ok(None))
            }
        }
        impl Drop for Temoin {
            fn drop(&mut self) {
                let _ = self.0.kill();
                let _ = self.0.wait();
            }
        }

        fn verrouiller(profil: &Path, hote: &str, pid: u32) {
            for (nom, cible) in [("SingletonLock", format!("{hote}-{pid}")), ("SingletonSocket", "/nulle/part".into()), ("SingletonCookie", "1".into())] {
                let _ = std::fs::remove_file(profil.join(nom));
                std::os::unix::fs::symlink(cible, profil.join(nom)).unwrap();
            }
        }

        fn verrouille(profil: &Path) -> bool {
            ["SingletonLock", "SingletonSocket", "SingletonCookie"].iter().any(|n| profil.join(n).symlink_metadata().is_ok())
        }

        #[test]
        fn un_orphelin_est_arrete_meme_s_il_ignore_sigterm() {
            for (nom, avant) in [("term", ""), ("kill", "trap '' TERM;")] {
                let p = dossier(nom);
                let mut t = Temoin::nouveau(faux(&p, avant));
                verrouiller(&p, &systeme::hote().unwrap(), t.0.id());
                assert_eq!(reprendre_profil(&p, Duration::from_millis(500)), None);
                assert!(!t.vit(), "{nom} : l'orphelin vit encore");
                assert!(!verrouille(&p));
            }
        }

        #[test]
        fn un_processus_d_un_autre_profil_ou_d_un_autre_hote_n_est_jamais_touche() {
            let p = dossier("etranger");
            let mut autre = Temoin::nouveau(faux(&dossier("etranger-ailleurs"), ""));
            verrouiller(&p, &systeme::hote().unwrap(), autre.0.id());
            assert!(reprendre_profil(&p, Duration::from_millis(200)).unwrap().contains("autre Chrome"));
            let mut meme = Temoin::nouveau(faux(&p, ""));
            verrouiller(&p, "autre-machine", meme.0.id());
            assert!(reprendre_profil(&p, Duration::from_millis(200)).unwrap().contains("autre ordinateur"));
            assert!(autre.vit() && meme.vit());
            assert!(verrouille(&p));
        }

        #[test]
        fn le_verrou_d_un_pid_mort_est_retire() {
            let p = dossier("mort");
            let mut mort = Command::new("/bin/true").spawn().unwrap();
            mort.wait().unwrap();
            verrouiller(&p, &systeme::hote().unwrap(), mort.id());
            assert_eq!(reprendre_profil(&p, GRACE), None);
            assert!(!verrouille(&p));
        }

        #[test]
        fn le_registre_tue_a_l_abandon_ferme_tout_et_refuse_ensuite() {
            let r: &'static Registre = Box::leak(Box::new(Registre::nouveau()));
            let p = dossier("registre");
            let abandonne = r.lancer(&mut faux(&p, ""), &p).unwrap();
            let pid = abandonne.id();
            assert!(r.occupe(&p));
            drop(abandonne);
            assert!(!systeme::vivant(pid) && !r.occupe(&p));

            let poli = r.lancer(&mut faux(&p, ""), &p).unwrap();
            let tetu = r.lancer(&mut faux(&p, "trap '' TERM;"), &p).unwrap();
            std::thread::sleep(Duration::from_millis(200));
            r.fermer_tout();
            assert!(poli.fini().is_some() && tetu.fini().is_some());
            assert!(r.lancer(&mut faux(&p, ""), &p).is_err());
        }
    }
}
