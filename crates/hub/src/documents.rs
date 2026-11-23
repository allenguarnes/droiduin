//! The files and folders an app was given through the desktop's file chooser and keeps
//! (`settings::DocumentGrant`), on its page, each with a Remove button. Removing one takes it
//! away at the app's next launch.

use gpui::{App, Entity, IntoElement, ParentElement as _, SharedString};
use gpui_component::{IconName, Sizable as _, button::Button};

use crate::{
    paths,
    prefs::Prefs,
    ui::{self, Card, Row},
};

/// `package`'s kept files and folders as a section; nothing when there are none.
pub fn given(prefs: &Entity<Prefs>, package: &str, cx: &App) -> Option<impl IntoElement> {
    let grants = prefs.read(cx).permissions().documents(package).to_vec();
    if grants.is_empty() {
        return None;
    }
    let rows = grants.into_iter().enumerate().map(|(i, grant)| {
        let kind = match grant.tree {
            true => "Folder",
            false => "File",
        };
        let access = match grant.write {
            true => "can read and change it",
            false => "can read it",
        };
        let name = grant.path.file_name().map_or_else(
            || grant.path.display().to_string(),
            |n| n.to_string_lossy().into_owned(),
        );
        let (prefs, owned, path) = (prefs.clone(), package.to_owned(), grant.path.clone());
        let remove = Button::new(SharedString::from(format!("document-remove-{i}")))
            .label("Remove")
            .small()
            .outline()
            .accessibility_label(format!("Remove {name}"))
            .on_click(move |_, _, cx| {
                eprintln!("hub: {owned}: removed {}", path.display());
                prefs.update(cx, |p, cx| {
                    p.edit_permissions(cx, |ps| {
                        ps.release_document(&owned, &path);
                    })
                });
            });
        let place = grant
            .path
            .parent()
            .map_or(String::new(), |d| format!(" in {}", paths::tilde(d)));
        Row::new(name)
            .leading(
                gpui_component::Icon::new(match grant.tree {
                    true => IconName::Folder,
                    false => IconName::File,
                })
                .small(),
            )
            .description(format!("{kind}{place}; the app {access}"))
            .control(remove)
    });
    Some(
        ui::section(
            "Files and folders",
            "Given to the app from your files. Removing one takes it away the next time the \
             app starts.",
            cx,
        )
        .child(Card::new().children(rows)),
    )
}
