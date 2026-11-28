//! « Passer » sur une lecture : un compteur de génération par source. Chaque demande garde la génération vue à son entrée ; une annulation
//! avance le compteur et coupe toutes les demandes déjà entrées. Une nouvelle demande n'efface jamais l'annulation d'une ancienne.

use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};

/// Ce que les lectures consultent entre deux étapes. Même nom que `AtomicBool::load`, qui le réalise aussi (tests).
pub trait Annule {
    fn load(&self, ordre: Ordering) -> bool;
}

impl Annule for AtomicBool {
    fn load(&self, ordre: Ordering) -> bool {
        AtomicBool::load(self, ordre)
    }
}

pub struct Generation(AtomicU64);

impl Generation {
    pub const fn nouvelle() -> Self {
        Generation(AtomicU64::new(0))
    }

    /// À prendre à l'entrée de la demande, avant toute attente.
    pub fn jeton(&'static self) -> Jeton {
        Jeton { source: self, vue: self.0.load(Ordering::SeqCst) }
    }

    pub fn annuler(&self) {
        self.0.fetch_add(1, Ordering::SeqCst);
    }
}

pub struct Jeton {
    source: &'static Generation,
    vue: u64,
}

impl Annule for Jeton {
    fn load(&self, ordre: Ordering) -> bool {
        self.source.0.load(ordre) != self.vue
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn une_nouvelle_demande_n_efface_pas_le_passer_d_avant() {
        static G: Generation = Generation::nouvelle();
        let ancienne = G.jeton();
        assert!(!ancienne.load(Ordering::SeqCst));
        G.annuler();
        let nouvelle = G.jeton();
        assert!(ancienne.load(Ordering::SeqCst), "l'ancienne reste annulée");
        assert!(!nouvelle.load(Ordering::SeqCst), "la nouvelle part normalement");
    }
}
