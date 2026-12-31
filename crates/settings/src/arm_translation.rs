//! ARM translation: whether Droiduin runs native code built only for ARM phones
//! (`arm64-v8a`) through its translator, the optional arm64 bridge component. On by
//! default; it does nothing until the component is installed. The hub's Advanced page sets
//! it (ARM translation); installs and app starts read it.
//!
//! Key: `droiduin.arm_translation` (`"off"`, absent when on; older versions wrote `"on"`).

use crate::{Namespace, Store};

const ON: (Namespace, &str) = (Namespace::Droiduin, "arm_translation");

impl Store {
    /// Whether ARM translation is on (see the [module docs](self)).
    pub fn arm_translation(&self) -> bool {
        self.get(ON.0, ON.1) != Some("off")
    }

    pub fn set_arm_translation(&mut self, on: bool) {
        self.set_or_remove(ON, (!on).then(|| "off".to_owned()));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn on_by_default_and_round_trips() {
        let mut store = Store::default();
        assert!(store.arm_translation());
        store.set_arm_translation(false);
        assert!(!store.arm_translation());
        assert_eq!(store.get(ON.0, ON.1), Some("off"));
        store.set_arm_translation(true);
        assert!(store.arm_translation());
        assert_eq!(store.entries(Namespace::Droiduin).count(), 0);
    }

    #[test]
    fn a_stored_on_stays_on() {
        let mut store = Store::default();
        store.set(ON.0, ON.1, "on".to_owned());
        assert!(store.arm_translation());
    }
}
