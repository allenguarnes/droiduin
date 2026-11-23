//! The files and folders an app was given through the desktop's file chooser and keeps
//! (`settings::DocumentGrant`), on its page, each with a Remove button. Removing one takes it
//! away at the app's next launch.

use gpui::{App, Entity, IntoElement, ParentElement as _, SharedString, Styled as _};
use gpui_component::{
    ActiveTheme as _, IconName, Sizable as _, StyledExt as _,
    button::{Button, ButtonGroup},
    label::Label,
    v_flex,
};

use crate::{prefs::Prefs, privacy};

/// `package`'s kept files and folders; nothing when there are none.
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
        let (prefs, owned, path) = (prefs.clone(), package.to_owned(), grant.path.clone());
        let remove = Button::new(SharedString::from(format!("document-remove-{i}")))
            .label("Remove")
            .icon(match grant.tree {
                true => IconName::Folder,
                false => IconName::File,
            })
            .small()
            .outline()
            .on_click(move |_, _, cx| {
                eprintln!("hub: {owned}: removed {}", path.display());
                prefs.update(cx, |p, cx| {
                    p.edit_permissions(cx, |ps| {
                        ps.release_document(&owned, &path);
                    })
                });
            });
        let name = grant.path.file_name().map_or_else(
            || grant.path.display().to_string(),
            |n| n.to_string_lossy().into_owned(),
        );
        let place = grant
            .path
            .parent()
            .map_or(String::new(), |d| format!(" in {}", d.display()));
        privacy::permission_row(
            None,
            name,
            Some(format!("{kind}{place}; the app {access}")),
            ButtonGroup::new(SharedString::from(format!("document-{i}"))).child(remove),
            cx,
        )
    });
    Some(
        v_flex()
            .pt_2()
            .child(Label::new("Files and folders").text_sm().font_semibold())
            .child(
                Label::new(
                    "Given to the app from your files. Removing one takes it away the next time \
                     the app starts.",
                )
                .text_sm()
                .text_color(cx.theme().muted_foreground),
            )
            .children(rows),
    )
}
