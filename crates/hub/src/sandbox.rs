//! The app sandbox in the hub: each app's Full access switch, the Privacy page's Storage
//! section (where Android's shared folders map), and a note when the sandbox can't work on
//! this system (`data/system/sandbox_status`, written by each launch).

use gpui::{
    App, Entity, InteractiveElement as _, IntoElement, ParentElement as _, PathPromptOptions,
    SharedString, Styled as _, Window, div,
};
use gpui_component::{
    ActiveTheme as _, Sizable as _,
    button::{Button, ButtonVariants as _},
    h_flex,
    label::Label,
    switch::Switch,
    v_flex,
};
use prefix::Prefix;
use settings::{Folder, Mapping, UserDirs};

use crate::{preferences::section, prefs::Prefs};

/// Why apps run unsandboxed here, if the last launch found so.
fn unavailable(prefix: &Prefix) -> Option<String> {
    let status = std::fs::read_to_string(prefix.sandbox_status()).ok()?;
    status
        .trim()
        .strip_prefix("unavailable: ")
        .map(str::to_owned)
}

/// "Not sandboxed on this system", when that is so.
pub fn status_note(prefix: &Prefix, cx: &App) -> Option<impl IntoElement> {
    let why = unavailable(prefix)?;
    Some(
        Label::new(format!(
            "Not sandboxed on this system: apps run with your full access, so \"Allow \
             privately\" can't keep them from your files. This system doesn't let programs \
             create user namespaces ({why})."
        ))
        .text_sm()
        .text_color(cx.theme().danger),
    )
}

/// The Full access switch of `package`, with what it means.
pub fn full_access(prefs: &Entity<Prefs>, package: &str, cx: &App) -> impl IntoElement {
    let on = prefs.read(cx).permissions().full_access(package);
    let (prefs, owned) = (prefs.clone(), package.to_owned());
    v_flex()
        .gap_1()
        .py_1()
        .child(
            Switch::new(SharedString::from(format!("full-access-{package}")))
                .label("Full access")
                .checked(on)
                .on_click(move |on: &bool, _: &mut Window, cx: &mut App| {
                    let on = *on;
                    eprintln!("hub: {owned} full access = {on}");
                    prefs.update(cx, |p, cx| {
                        p.edit_permissions(cx, |ps| {
                            ps.apps.entry(owned.clone()).or_default().full_access = on
                        })
                    });
                }),
        )
        .child(
            Label::new(
                "Off (recommended): the app sees only its own files and the folders you share \
                 with it, and reaches only the desktop services it needs. On: it can read and \
                 change everything in your home folder, like any program you run. Takes effect \
                 the next time the app starts.",
            )
            .text_sm()
            .text_color(cx.theme().muted_foreground),
        )
}

/// The Privacy page's Storage section: each shared folder, where it maps, and the controls.
pub fn storage_section(prefs: &Entity<Prefs>, cx: &App) -> impl IntoElement {
    let dirs = UserDirs::load();
    let perms = prefs.read(cx).permissions().clone();
    let muted = cx.theme().muted_foreground;
    let rows = Folder::ALL.into_iter().map(|folder| {
        let mapping = perms.folder(folder);
        let resolved = dirs.resolve(folder, &mapping);
        let shown = match (&mapping, &resolved) {
            (Mapping::Unmapped, _) => "Kept in Droiduin".to_owned(),
            (Mapping::Default, Some(p)) => format!("{} (default)", p.display()),
            (_, Some(p)) => p.display().to_string(),
            (_, None) => format!(
                "Kept in Droiduin: {} is not a folder you can share",
                match &mapping {
                    Mapping::Folder(p) => p.display().to_string(),
                    _ => dirs.default_folder(folder).display().to_string(),
                }
            ),
        };
        let set = move |mapping: Mapping, prefs: &Entity<Prefs>, cx: &mut App| {
            eprintln!("hub: shared folder {} = {mapping:?}", folder.key());
            prefs.update(cx, |p, cx| {
                p.edit_permissions(cx, |ps| ps.set_folder(folder, mapping))
            });
        };
        let id = |what: &str| SharedString::from(format!("folder-{what}-{}", folder.key()));
        let (pick, reset, unmap) = (prefs.clone(), prefs.clone(), prefs.clone());
        // Rows can read alike (Pictures and DCIM share a default): ids keep them apart.
        h_flex()
            .id(id("row"))
            .gap_4()
            .py_1()
            .child(div().w_32().child(folder.name()))
            .child(
                div()
                    .flex_1()
                    .overflow_hidden()
                    .child(Label::new(shown).text_sm().text_color(muted)),
            )
            .child(
                Button::new(id("pick"))
                    .label("Choose folder…")
                    .small()
                    .outline()
                    .on_click(move |_, _, cx| {
                        let picked = cx.prompt_for_paths(PathPromptOptions {
                            files: false,
                            directories: true,
                            multiple: false,
                            prompt: Some("Share".into()),
                        });
                        let prefs = pick.clone();
                        cx.spawn(async move |cx| {
                            let Ok(Ok(Some(paths))) = picked.await else {
                                return;
                            };
                            if let Some(dir) = paths.into_iter().next() {
                                let _ = cx.update(|cx| set(Mapping::Folder(dir), &prefs, cx));
                            }
                        })
                        .detach();
                    }),
            )
            .child(
                Button::new(id("default"))
                    .label("Default")
                    .small()
                    .ghost()
                    .on_click(move |_, _, cx| set(Mapping::Default, &reset, cx)),
            )
            .child(
                Button::new(id("unmap"))
                    .label("Keep in Droiduin")
                    .small()
                    .ghost()
                    .on_click(move |_, _, cx| set(Mapping::Unmapped, &unmap, cx)),
            )
    });
    section(
        "Storage",
        "Apps you allow to use photos, media and files see these folders of yours as their \
         Download, Documents, Pictures, DCIM, Music and Movies folders; nothing else of your \
         home. Apps allowed privately, or not allowed, get folders of their own instead. A \
         folder kept in Droiduin stays inside Droiduin's own storage. Changes apply the next \
         time an app starts; a running app with access is stopped.",
        cx,
    )
    .children(rows)
}
