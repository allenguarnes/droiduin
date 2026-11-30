//! ARM translation: whether Droiduin runs native code built only for ARM phones
//! (`arm64-v8a`) through its translator, the optional arm64 bridge component. Off by
//! default and experimental: translated code is slower than native. The hub's Developer page
//! sets it (Experimental); installs and app starts read it.
//!
//! Key: `droiduin.arm_translation` (`"on"`, absent when off).

use crate::{Namespace, Store};

const ON: (Namespace, &str) = (Namespace::Droiduin, "arm_translation");

impl Store {
    /// Whether ARM translation is on (see the [module docs](self)).
    pub fn arm_translation(&self) -> bool {
        self.get(ON.0, ON.1) == Some("on")
    }

    pub fn set_arm_translation(&mut self, on: bool) {
        self.set_or_remove(ON, on.then(|| "on".to_owned()));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn off_by_default_and_round_trips() {
        let mut store = Store::default();
        assert!(!store.arm_translation());
        store.set_arm_translation(true);
        assert!(store.arm_translation());
        store.set_arm_translation(false);
        assert_eq!(store.entries(Namespace::Droiduin).count(), 0);
    }
}
