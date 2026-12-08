//! Who picks pictures, videos and files for apps, a card on the Links page: the desktop's
//! file chooser (the default) or one installed app's picker. An app's implicit
//! `ACTION_PICK` of pictures or videos and `ACTION_GET_CONTENT` go to the chosen app when its
//! activities take them (the framework's `DocumentPicker`); the rest, everything while the
//! chosen app is not installed, and the other document actions (opening, saving, folders)
//! stay with the desktop's chooser. The choice is `droiduin.picker_app` in the settings
//! store ([`settings::Store::picker_app`]), which apps read and never write.
//!
//! The apps offered have a picker other apps can start
//! ([`system::index::Index::pickers`]).

use gpui::{App, Entity, ParentElement as _, SharedString};
use gpui_component::{Icon, IconName, Sizable as _};
use prefix::packages::Package;

use crate::{
    prefs::Prefs,
    ui::{self, AppIcon, Card, Row},
};

/// The packages of `packages` with a picker, in list order (`index` reads one app's).
fn apps(packages: &[Package], index: impl Fn(&str) -> system::index::Index) -> Vec<&Package> {
    packages
        .iter()
        .filter(|p| index(&p.name).pickers().next().is_some())
        .collect()
}

/// The card: the desktop's file chooser and each app with a picker of `packages`, the one in
/// use marked (the desktop's when the chosen app is gone or has no picker).
pub fn card(
    prefs: &Entity<Prefs>,
    packages: &[Package],
    index: impl Fn(&str) -> system::index::Index,
    cx: &App,
) -> Card {
    let apps = apps(packages, index);
    let chosen = prefs
        .read(cx)
        .store()
        .picker_app()
        .filter(|c| apps.iter().any(|p| p.name == *c))
        .map(str::to_owned);
    let choose = |package: Option<String>| {
        let prefs = prefs.clone();
        move |_: &mut gpui::Window, cx: &mut App| {
            eprintln!(
                "hub: picker {}",
                package.as_deref().unwrap_or("desktop file chooser")
            );
            prefs.update(cx, |p, cx| {
                p.edit(cx, |s| s.set_picker_app(package.as_deref()))
            });
        }
    };
    let desktop = Row::new("Desktop file chooser")
        .leading(Icon::new(IconName::Folder).small())
        .description("Your desktop's own window for choosing files.")
        .control(ui::use_button(
            "picker-desktop",
            chosen.is_none(),
            choose(None),
        ));
    let rows = apps.into_iter().map(|p| {
        Row::new(p.label.clone())
            .leading(AppIcon::new(&p.name, &p.label, 32.))
            .description(p.name.clone())
            .control(ui::use_button(
                format!("picker-{}", p.name),
                chosen.as_deref() == Some(p.name.as_str()),
                choose(Some(p.name.clone())),
            ))
    });
    Card::new()
        .header(
            "Picking pictures and files",
            Some(SharedString::from(
                "What opens when an app asks you for a picture, a video or a file. An app \
                 chosen here picks what it accepts; your desktop's file chooser picks the \
                 rest, and always opens and saves documents.",
            )),
        )
        .child(desktop)
        .children(rows)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn package(name: &str) -> Package {
        Package {
            name: name.into(),
            version_code: 1,
            version_name: "1".into(),
            label: name.to_uppercase(),
            apk: String::new(),
            install_time_ms: 0,
            installer: None,
            uid: None,
        }
    }

    #[test]
    fn apps_are_those_with_a_picker() {
        let gallery = "droiduin-components 5\n\
            activity\tcom.g.Pick\t3\t-\tcom.g\n\
            filter\t0\n\
            action\tandroid.intent.action.PICK\n\
            category\tandroid.intent.category.DEFAULT\n\
            type\timage/*\n";
        let viewer = "droiduin-components 5\n\
            activity\tcom.v.View\t3\t-\tcom.v\n\
            filter\t0\n\
            action\tandroid.intent.action.VIEW\n\
            category\tandroid.intent.category.DEFAULT\n\
            type\timage/*\n";
        let packages = [package("com.g"), package("com.v")];
        let got = apps(&packages, |p| {
            system::index::Index::parse(match p {
                "com.g" => gallery,
                _ => viewer,
            })
            .unwrap()
        });
        let names: Vec<&str> = got.iter().map(|p| p.name.as_str()).collect();
        assert_eq!(names, ["com.g"]);
    }
}
