//! The app sandbox in the hub: each app's Full access switch, the "Unsandboxed" badge of
//! apps outside the sandbox (their page, the Monitor), the Privacy page's Storage
//! section (where Android's shared folders map), and a note when the sandbox can't work on
//! this system (`data/system/sandbox_status`, written by each launch) or the desktop's
//! compositor can't keep apps from its privileged features (`data/system/display_status`).

use gpui::{
    App, Entity, InteractiveElement as _, IntoElement, ParentElement as _, PathPromptOptions,
    SharedString, StatefulInteractiveElement as _, Styled as _, Window, div,
};
use gpui_component::{Sizable as _, alert::Alert, switch::Switch, tag::Tag, tooltip::Tooltip};
use prefix::Prefix;
use settings::{Folder, Mapping, UserDirs};

use crate::{
    paths,
    prefs::Prefs,
    ui::{self, Card, Row},
};

/// Why the sandbox can't be set up here, if the last launch found so.
fn unavailable(prefix: &Prefix) -> Option<String> {
    let status = std::fs::read_to_string(prefix.sandbox_status()).ok()?;
    status
        .trim()
        .strip_prefix("unavailable: ")
        .map(str::to_owned)
}

/// Whether the last sandboxed launch with a display found no security contexts.
fn display_unrestricted(prefix: &Prefix) -> bool {
    std::fs::read_to_string(prefix.display_status()).is_ok_and(|s| s.trim() == "unrestricted")
}

/// That apps can't be sandboxed on this system, or that the display isn't, when that is so.
pub fn status_note(prefix: &Prefix) -> Option<Alert> {
    let Some(why) = unavailable(prefix) else {
        return display_unrestricted(prefix).then(|| {
            Alert::warning(
                "display-status",
                "Your desktop doesn't support Wayland security contexts, so apps' native code \
                 could capture the screen, read the clipboard or type into other windows where \
                 the desktop offers that to programs.",
            )
            .title("The display isn't sandboxed")
        });
    };
    Some(
        Alert::error(
            "sandbox-status",
            format!(
                "The app sandbox can't be set up on this system ({why}), so apps start only \
                 with Full access, which gives them your full access."
            ),
        )
        .title("Apps can't be sandboxed on this system"),
    )
}

/// The badge's tooltips (they size to their text, so the lines are broken here).
pub const RUNS_UNSANDBOXED: &str = "This app is running outside the sandbox. It can read and\n\
    change everything in your home folder, like any program you run.";
const STILL_UNSANDBOXED: &str = "This app is still running outside the sandbox: it can read and\n\
    change everything in your home folder. Full access is off now,\n\
    so it will be sandboxed the next time it starts.";
const STARTS_UNSANDBOXED: &str = "Full access is on, so this app starts outside the sandbox. It can\n\
    read and change everything in your home folder, like any\n\
    program you run.";

/// The "Unsandboxed" badge, saying why on hover.
pub fn unsandboxed_tag(id: impl Into<SharedString>, why: &'static str) -> impl IntoElement {
    div()
        .id(id.into())
        .flex_shrink_0()
        .child(Tag::warning().small().child("Unsandboxed"))
        .aria_description(why)
        .tooltip(move |window, cx| Tooltip::new(why).build(window, cx))
}

/// The badge on an app's page, if it runs outside the sandbox (`running`) or will the next
/// time it starts (`full_access`).
pub fn page_tag(running: bool, full_access: bool) -> Option<impl IntoElement> {
    let why = match (running, full_access) {
        (true, true) => RUNS_UNSANDBOXED,
        (true, false) => STILL_UNSANDBOXED,
        (false, true) => STARTS_UNSANDBOXED,
        (false, false) => return None,
    };
    Some(unsandboxed_tag("app-unsandboxed", why))
}

/// The Full access row of `package`: its switch and what it means.
pub fn full_access(prefs: &Entity<Prefs>, package: &str, cx: &App) -> Row {
    const LABEL: &str = "Full access";
    let on = prefs.read(cx).permissions().full_access(package);
    let (prefs, owned) = (prefs.clone(), package.to_owned());
    Row::new(LABEL)
        .description(
            "Off (recommended): the app sees only its own files and the folders you share \
             with it, and reaches only the desktop services it needs. On: it can read and \
             change everything in your home folder, like any program you run. Takes effect \
             the next time the app starts.",
        )
        .control(
            Switch::new(SharedString::from(format!("full-access-{package}")))
                .checked(on)
                .accessibility_label(LABEL)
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
}

/// The choices for a shared folder, in order: where it maps.
const FOLDER_CHOICES: [(&str, &str); 3] = [
    ("default", "Default"),
    ("pick", "Choose folder…"),
    ("unmap", "Keep in Droiduin"),
];

/// The Privacy page's Storage section: each shared folder, where it maps, and the choice.
pub fn storage_section(prefs: &Entity<Prefs>, cx: &App) -> impl IntoElement {
    let dirs = UserDirs::load();
    let perms = prefs.read(cx).permissions().clone();
    let rows = Folder::ALL.into_iter().map(|folder| {
        let mapping = perms.folder(folder);
        let resolved = dirs.resolve(folder, &mapping);
        let shown = match (&mapping, &resolved) {
            (Mapping::Unmapped, _) => "Kept in Droiduin".to_owned(),
            (Mapping::Default, Some(p)) => format!("{} (default)", paths::tilde(p)),
            (_, Some(p)) => paths::tilde(p),
            (_, None) => format!(
                "Kept in Droiduin: {} is not a folder you can share",
                match &mapping {
                    Mapping::Folder(p) => paths::tilde(p),
                    _ => paths::tilde(&dirs.default_folder(folder)),
                }
            ),
        };
        let selected = match mapping {
            Mapping::Default => 0,
            Mapping::Folder(_) => 1,
            Mapping::Unmapped => 2,
        };
        let prefs = prefs.clone();
        // Rows can read alike (Pictures and DCIM share a default): ids keep them apart.
        let choice = ui::segmented(
            SharedString::from(format!("folder-{}", folder.key())),
            FOLDER_CHOICES,
            Some(selected),
            move |i, _, cx| match i {
                0 => set_folder(folder, Mapping::Default, &prefs, cx),
                2 => set_folder(folder, Mapping::Unmapped, &prefs, cx),
                _ => pick_folder(folder, prefs.clone(), cx),
            },
        );
        Row::new(folder.name()).description(shown).control(choice)
    });
    ui::section(
        "Storage",
        "Apps you allow to use photos, media and files see these folders of yours as their \
         own; nothing else of your home.",
        cx,
    )
    .child(Card::new().children(rows))
    .child(ui::muted(
        "Apps allowed privately, or not allowed, get folders of their own instead. A folder \
         kept in Droiduin stays inside Droiduin's own storage. Changes apply the next time an \
         app starts; a running app with access is stopped.",
        cx,
    ))
}

fn set_folder(folder: Folder, mapping: Mapping, prefs: &Entity<Prefs>, cx: &mut App) {
    eprintln!("hub: shared folder {} = {mapping:?}", folder.key());
    prefs.update(cx, |p, cx| {
        p.edit_permissions(cx, |ps| ps.set_folder(folder, mapping))
    });
}

/// Asks for a folder in the desktop's chooser and shares it as `folder`.
fn pick_folder(folder: Folder, prefs: Entity<Prefs>, cx: &mut App) {
    let picked = cx.prompt_for_paths(PathPromptOptions {
        files: false,
        directories: true,
        multiple: false,
        prompt: Some("Share".into()),
    });
    cx.spawn(async move |cx| {
        let Ok(Ok(Some(paths))) = picked.await else {
            return;
        };
        if let Some(dir) = paths.into_iter().next() {
            cx.update(|cx| set_folder(folder, Mapping::Folder(dir), &prefs, cx));
        }
    })
    .detach();
}
