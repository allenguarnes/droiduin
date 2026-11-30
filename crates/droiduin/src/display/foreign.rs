//! Toplevels of different processes tied together, as Android shows one task in one place:
//! an app's task window is exported ([`Display::export`]), its handle reported as
//! [`Event::Exported`], and a toplevel of another process given that handle
//! ([`Display::set_foreign_parent`]) becomes its child: the compositor stacks it above the app's
//! window and places it over it, and, as a modal dialog (`xdg_dialog_v1.set_modal`), keeps
//! the app's window from taking input while it is up. Desktops that list transient windows
//! under their parent give it no taskbar entry of its own.
//!
//! Droiduin's system dialogs attach this way to the app that asked (`system_dialog`), and an
//! activity started for another app to the caller's window. Each process keeps drawing and
//! taking input for its own surfaces: a system dialog stays out of the app's reach.
//!
//! A modal tie ends with `unset_modal` before the dialog object goes: compositors re-check
//! the parent on that request (Hyprland lifts its dimming of the parent then), and may not
//! when the object is only destroyed.
//!
//! Without the globals (cage, weston) nothing is exported and parents are ignored: the
//! windows stay toplevels of their own, as before. A handle the compositor doesn't know (or
//! whose window went) gets `zxdg_imported_v2.destroyed`, which unties the child.
//!
//! Spec: unstable/xdg-foreign/xdg-foreign-unstable-v2.xml, staging/xdg-dialog/xdg-dialog-v1.xml.

use smithay_client_toolkit::{
    dispatch2::Dispatch2,
    reexports::protocols::xdg::{
        dialog::v1::client::{xdg_dialog_v1::XdgDialogV1, xdg_wm_dialog_v1::XdgWmDialogV1},
        foreign::zv2::client::{
            zxdg_exported_v2::{self, ZxdgExportedV2},
            zxdg_exporter_v2::ZxdgExporterV2,
            zxdg_imported_v2::{self, ZxdgImportedV2},
            zxdg_importer_v2::ZxdgImporterV2,
        },
    },
    shell::WaylandSurface as _,
};
use wayland_client::{Connection, QueueHandle, globals::GlobalList};

use super::{Display, Event, NoEvents, State, WindowId, window::Shell};

/// The globals, each optional.
pub(super) struct Globals {
    exporter: Option<ZxdgExporterV2>,
    importer: Option<ZxdgImporterV2>,
    dialogs: Option<XdgWmDialogV1>,
}

impl Globals {
    pub(super) fn bind(globals: &GlobalList, qh: &QueueHandle<State>) -> Globals {
        Globals {
            exporter: globals.bind(qh, 1..=1, NoEvents).ok(),
            importer: globals.bind(qh, 1..=1, NoEvents).ok(),
            dialogs: globals.bind(qh, 1..=1, NoEvents).ok(),
        }
    }
}

/// A toplevel's ties: its export, and the foreign parent it is a child of. Destroyed before
/// the toplevel (`Display::destroy_window` drops them first, and they come first in `Win`).
#[derive(Default)]
pub(super) struct Links {
    exported: Option<ZxdgExportedV2>,
    parent: Option<Parent>,
}

struct Parent {
    imported: ZxdgImportedV2,
    dialog: Option<XdgDialogV1>,
    modal: bool,
}

impl Drop for Parent {
    fn drop(&mut self) {
        if let Some(d) = &self.dialog {
            if self.modal {
                d.unset_modal();
            }
            d.destroy();
        }
        self.imported.destroy();
    }
}

impl Drop for Links {
    fn drop(&mut self) {
        self.parent = None;
        if let Some(e) = &self.exported {
            e.destroy();
        }
    }
}

/// User data of a window's `zxdg_exported_v2` and `zxdg_imported_v2`.
struct Of(WindowId);

impl Display {
    /// Exports toplevel `id`: its handle comes as [`Event::Exported`]. Nothing without the
    /// exporter global, or when it is already exported.
    pub fn export(&mut self, id: WindowId) {
        let qh = self.queue.handle();
        let s = &mut self.state;
        let Some(exporter) = &s.foreign.exporter else {
            if crate::run::verbose() {
                eprintln!("I/droiduin: window {id}: no zxdg_exporter_v2, not exported");
            }
            return;
        };
        let Some(w) = s.windows.get_mut(id as usize).and_then(Option::as_mut) else {
            return;
        };
        if w.links.exported.is_some() || !matches!(w.shell, Shell::Toplevel(_)) {
            return;
        }
        w.links.exported = Some(exporter.export_toplevel(w.shell.wl_surface(), &qh, Of(id)));
    }

    /// Makes toplevel `id` a child of the toplevel another process exported as `handle` (a
    /// modal dialog of it with `modal`), or of none. Whether the compositor took the tie
    /// (it has the globals); it may still drop it later (`destroyed`).
    pub fn set_foreign_parent(&mut self, id: WindowId, handle: Option<&str>, modal: bool) -> bool {
        let qh = self.queue.handle();
        let s = &mut self.state;
        let Some(w) = s.windows.get_mut(id as usize).and_then(Option::as_mut) else {
            return false;
        };
        let Shell::Toplevel(toplevel) = &w.shell else {
            return false;
        };
        w.links.parent = None;
        let (Some(handle), Some(importer)) = (handle, &s.foreign.importer) else {
            if handle.is_some() && crate::run::verbose() {
                eprintln!("I/droiduin: window {id}: no zxdg_importer_v2, no parent");
            }
            return false;
        };
        let imported = importer.import_toplevel(handle.to_owned(), &qh, Of(id));
        imported.set_parent_of(toplevel.wl_surface());
        let dialog = s.foreign.dialogs.as_ref().map(|d| {
            let dialog = d.get_xdg_dialog(toplevel.xdg_toplevel(), &qh, NoEvents);
            if modal {
                dialog.set_modal();
            }
            dialog
        });
        if crate::run::verbose() {
            eprintln!(
                "I/droiduin: window {id}: child of a foreign toplevel{}",
                match (&dialog, modal) {
                    (Some(_), true) => ", modal",
                    (Some(_), false) => ", dialog",
                    (None, _) => " (no xdg_wm_dialog_v1)",
                }
            );
        }
        w.links.parent = Some(Parent {
            imported,
            dialog,
            modal,
        });
        true
    }
}

impl Dispatch2<ZxdgExportedV2, State> for Of {
    fn event(
        &self,
        state: &mut State,
        _: &ZxdgExportedV2,
        event: zxdg_exported_v2::Event,
        _: &Connection,
        _: &QueueHandle<State>,
    ) {
        if let zxdg_exported_v2::Event::Handle { handle } = event {
            if crate::run::verbose() {
                eprintln!("I/droiduin: window {}: exported", self.0);
            }
            state.events.push_back(Event::Exported {
                window: self.0,
                handle,
            });
        }
    }
}

impl Dispatch2<ZxdgImportedV2, State> for Of {
    fn event(
        &self,
        state: &mut State,
        imported: &ZxdgImportedV2,
        event: zxdg_imported_v2::Event,
        _: &Connection,
        _: &QueueHandle<State>,
    ) {
        if let zxdg_imported_v2::Event::Destroyed = event
            && let Some(w) = state.win_mut(self.0)
            && w.links
                .parent
                .as_ref()
                .is_some_and(|p| &p.imported == imported)
        {
            w.links.parent = None;
            eprintln!("I/droiduin: window {}: its foreign parent went", self.0);
        }
    }
}
