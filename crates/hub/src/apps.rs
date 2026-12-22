//! The Apps page: installed packages (icon, label, package, version) with a search box, a
//! filter, an order and a list or grid view (`app_list`), and each app's own page: its permission answers, special access (Install other apps,
//! Full access, see `sandbox`), its language (`language`), its theme (`preferences`), the web links it opens
//! (`open_by_default`), its links, kept files and folders, and its data, then a collapsed
//! Advanced section (Touch input, Key mapping, its memory limit, `settings::heap`). Actions run the `droiduin` CLI
//! (launch, uninstall, install, verify-links, clear-data); their progress shows in an output
//! card. The list reloads when `packages.list` changes.
//!
//! An app's page has a copy button after its name and one after its package name, for
//! pasting them into a compatibility report.
//!
//! An app's page says what its native code runs as (`native_code`, from what its install
//! recorded, read with the list); an app that runs translated ARM code has an ARM badge in the
//! list and the grid, and on its page. An app that ships a protection library has a notice on
//! its page (`protection`).
//!
//! Each app shows whether it runs (`running`): its Launch button reads "Launching…" until
//! its window is up, then "Show" (a launch of a running app brings it forward); a badge on its
//! icon in the list and the grid (a tag on its page) says Running, Crashed, or Didn't start
//! when its last run refused to start it (its sandbox could not be set up:
//! `running::Crash::not_started`). A crashed app's page says why, with its log; one that
//! didn't start says why, with a button that scrolls its page to its Full access switch
//! (Special access) instead of a log, which holds only the refusal; a run that kept no log
//! (started from a terminal without `--log`, or ended before starting it) says so instead of
//! offering an earlier run's log, and how to keep one. A running (or launching) app's page
//! has Force stop, which after a confirmation ends all its processes
//! (`droiduin stop`), even when it hangs; the app then counts as stopped, not crashed. An
//! app that crashed out of Java heap points to its memory limit.
//!
//! A package without a desktop entry has no launcher activity (`droiduin install` writes
//! entries for apps only): it is an add-on, such as a plugin its app installed through its
//! `PackageInstaller` (the installer in its `packages.list` line names that app). Add-ons
//! can't be launched.
//!
//! Packages a Components entry installed (microG's, installer `droiduin-component`) show with
//! a Component tag, and their page links to that entry instead of offering Uninstall: the
//! entry installs, updates and removes them together, and keeps its own record of them.

use std::{
    cell::{Cell, RefCell},
    collections::{HashMap, VecDeque},
    io::{BufRead as _, BufReader},
    path::{Path, PathBuf},
    process::{Command, Stdio},
    rc::Rc,
    time::SystemTime,
};

use gpui::{
    App, AppContext as _, Context, Entity, EventEmitter, InteractiveElement as _, IntoElement,
    ParentElement as _, PathPromptOptions, Render, ScrollHandle, SharedString,
    StatefulInteractiveElement as _, Styled as _, Window, div, prelude::FluentBuilder as _, px,
};
use gpui_component::{
    ActiveTheme as _, Disableable as _, Icon, IconName, Selectable as _, Sizable as _,
    StyledExt as _, WindowExt as _,
    alert::Alert,
    button::{Button, ButtonGroup, ButtonVariant, ButtonVariants as _},
    checkbox::Checkbox,
    clipboard::Clipboard,
    h_flex,
    input::{Input, InputEvent, InputState},
    scroll::ScrollableElement as _,
    spinner::Spinner,
    switch::Switch,
    tag::Tag,
    tooltip::Tooltip,
    v_flex,
};
use gpui_kit_assets::IconName as Lucide;

use prefix::{
    Prefix, microg,
    native_code::NativeCode,
    packages::{self, Package},
};

use crate::{
    app_list::{self, Choice, Filter, Sort, View},
    documents,
    install_prompt::{self, Prompt},
    paths,
    prefs::Prefs,
    privacy,
    running::{self, Crash, RunLog, Runs, State},
    sandbox, store_move,
    ui::{self, AppIcon, Card, Page, Row},
};

/// Asks for the Components page, opened at this entry.
pub struct ShowComponent(pub &'static str);

impl EventEmitter<ShowComponent> for AppsPage {}

/// Asks for the Networking page's activity of this app.
pub struct ShowNetworkActivity(pub String);

impl EventEmitter<ShowNetworkActivity> for AppsPage {}

/// The Components entry that installed `p`, if one did.
fn component(p: &Package) -> Option<&'static str> {
    (microg::is_reserved(&p.name) && p.installer.as_deref() == Some(microg::INSTALLER))
        .then_some(crate::components::microg::KEY)
}

fn component_tag() -> Tag {
    Tag::secondary().small().child("Component")
}

/// What an installed package is.
#[derive(Debug, Clone, PartialEq)]
enum Kind {
    /// An app: it has a launcher activity.
    App,
    /// An add-on, with the label of the app that installed it, if one did.
    AddOn(Option<String>),
}

/// How the last CLI command (or data clearing) went.
#[derive(Clone, Copy, PartialEq)]
enum Outcome {
    Running,
    Done,
    Failed,
}

/// The output card: what ran, how it went, and the command's output when it failed.
struct Output {
    title: SharedString,
    outcome: Outcome,
    /// "Done.", "Failed (…).", or nothing while running.
    status: Option<SharedString>,
    log: Vec<SharedString>,
    /// The app an install from the prompt installed, which Open launches once it is done.
    opens: Option<String>,
}

pub struct AppsPage {
    prefix: Prefix,
    prefs: Entity<Prefs>,
    packages: Vec<Package>,
    /// What each package's native code runs as, read when the list is.
    native: HashMap<String, NativeCode>,
    /// The app whose page is open (the list when none), its last real accesses, the
    /// languages it supports and the protection libraries its install found.
    selected: Option<String>,
    access: settings::AccessLog,
    languages: Vec<String>,
    protection: Vec<String>,
    /// Whether the app whose page is open runs outside the sandbox now.
    unsandboxed: bool,
    /// Its domains and the other apps', for its Open by default section.
    links: crate::open_by_default::Links,
    /// The file types it opens, for its "Open supported files".
    files: crate::open_by_default::Files,
    /// Its shortcuts in the app menu.
    pinned: Vec<crate::pinned_shortcuts::Pinned>,
    search: Entity<InputState>,
    output: Option<Output>,
    runs: Runs,
    /// The app whose key mapping editor is to open once its launch has its window up.
    edit_keys: Option<String>,
    /// The open app's Window section.
    window_size: Entity<crate::windows::AppWindow>,
    /// This machine's RAM in MB, which bounds the memory limits offered.
    ram_mb: Option<u64>,
    /// The packages the list last showed, in order, for its log line.
    listed: RefCell<String>,
    /// The APK being asked about (`install_prompt`), and those waiting their turn.
    prompt: Option<Prompt>,
    queued: VecDeque<PathBuf>,
    /// The page shows, and the run states are followed.
    shown: bool,
    /// The permissions the app being uninstalled requests, until its uninstall ends.
    uninstalling: Option<Vec<String>>,
    /// Storages (Calendar, Contacts) holding data that no app uses since an uninstall, which the
    /// user is asked to keep or remove: package, label and what it keeps.
    released: Vec<(String, SharedString, SharedString)>,
    /// The open app's data in each of its stores, once read, per group with a store of
    /// Droiduin's own it uses.
    stores: Option<(String, Vec<(settings::Group, store_move::Stores)>)>,
    /// The open app's page scrolls with it, and to its Special access section once this is
    /// set (the card of a start that was refused).
    page_scroll: ScrollHandle,
    reveal_access: Rc<Cell<bool>>,
}

/// How wide an app's card is in the grid view.
const GRID_TILE: gpui::Pixels = px(165.);

impl AppsPage {
    pub fn new(
        prefix: Prefix,
        prefs: Entity<Prefs>,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) -> AppsPage {
        let list = prefix.packages_list();
        let packages = read(&list);
        match crate::packages::watch(&list) {
            Ok(changes) => {
                cx.spawn(async move |this, cx| {
                    while changes.recv().await.is_ok() {
                        let packages = read(&list);
                        if this
                            .update(cx, |p, cx| p.set_packages(packages, cx))
                            .is_err()
                        {
                            break;
                        }
                    }
                })
                .detach();
            }
            Err(e) => eprintln!("hub: watching {} failed: {e}", list.display()),
        }
        // Esc empties the search (as GNOME's search fields do) rather than leave the page.
        let search = cx.new(|cx| {
            InputState::new(window, cx)
                .placeholder("Search apps")
                .clean_on_escape()
        });
        cx.subscribe(&search, |_, _, e: &InputEvent, cx| {
            if matches!(e, InputEvent::Change) {
                cx.notify();
            }
        })
        .detach();
        cx.observe(&prefs, |_, _, cx| cx.notify()).detach();
        let window_size = cx.new(|cx| crate::windows::AppWindow::new(prefs.clone(), window, cx));
        match running::watch(&prefix) {
            Ok(changes) => {
                cx.spawn(async move |this, cx| {
                    // Refreshes the states while the page shows; whether it shows.
                    let refresh = |p: &mut AppsPage, cx: &mut Context<AppsPage>| {
                        if p.shown {
                            p.refresh_runs(cx);
                        }
                        p.shown
                    };
                    while changes.recv().await.is_ok() {
                        match this.update(cx, refresh) {
                            Ok(true) => {}
                            Ok(false) => continue,
                            Err(_) => break,
                        }
                        // Again after a moment: a lock's last close is reported before it goes.
                        cx.background_executor().timer(running::SETTLE).await;
                        if this.update(cx, refresh).is_err() {
                            break;
                        }
                    }
                })
                .detach();
            }
            Err(e) => eprintln!("hub: watching the apps' run states failed: {e}"),
        }
        let mut runs = Runs::new(prefix.clone());
        runs.refresh(packages.iter().map(|p| p.name.as_str()));
        AppsPage {
            runs,
            edit_keys: None,
            native: native_code(&prefix, &packages),
            packages,
            prefs,
            selected: None,
            access: settings::AccessLog::default(),
            languages: Vec::new(),
            protection: Vec::new(),
            unsandboxed: false,
            links: Default::default(),
            files: Default::default(),
            pinned: Vec::new(),
            prefix,
            search,
            output: None,
            uninstalling: None,
            released: Vec::new(),
            stores: None,
            page_scroll: ScrollHandle::new(),
            reveal_access: Rc::default(),
            window_size,
            ram_mb: settings::heap::ram_mb(),
            listed: RefCell::default(),
            prompt: None,
            queued: VecDeque::new(),
            shown: false,
        }
    }

    /// Follows the apps' run states while the page shows: at once, then on each change
    /// `running::watch` reports. Hidden, the states aren't read; a launch from the hub is still
    /// followed (`launch`).
    pub fn set_shown(&mut self, shown: bool, cx: &mut Context<Self>) {
        if self.shown == shown {
            return;
        }
        self.shown = shown;
        if shown {
            self.refresh_runs(cx);
        }
    }

    /// Opens `package`'s page (`--page app:<package>`: an app's settings intent).
    pub fn show_package(&mut self, package: &str, cx: &mut Context<Self>) {
        eprintln!("hub: showing app {package}");
        self.open(package, cx);
    }

    /// Opens `package`'s page.
    fn open(&mut self, package: &str, cx: &mut Context<Self>) {
        eprintln!("hub: app page {package}");
        self.selected = Some(package.to_owned());
        self.page_scroll = ScrollHandle::new();
        self.reveal_access.set(false);
        self.access = settings::AccessLog::load(&settings::access_log_path(&self.prefix.root))
            .unwrap_or_default();
        self.languages = crate::language::supported(&self.prefix.app_dir(package));
        self.read_protection(package);
        self.read_unsandboxed();
        self.read_links(package);
        self.files = crate::open_by_default::Files::read(package, None);
        self.pinned = crate::pinned_shortcuts::read(package);
        self.stores = None;
        self.read_stores(package, cx);
        cx.notify();
    }

    /// Reads `package`'s stores in the background, for each group with a store of
    /// Droiduin's own it uses (the calendar, contacts, call log).
    fn read_stores(&mut self, package: &str, cx: &mut Context<Self>) {
        let groups: Vec<settings::Group> = self
            .prefs
            .read(cx)
            .permissions()
            .apps
            .get(package)
            .map(|a| {
                store_move::GROUPS
                    .into_iter()
                    .filter(|g| a.declared.contains(g))
                    .collect()
            })
            .unwrap_or_default();
        if groups.is_empty() {
            return;
        }
        let package = package.to_owned();
        cx.spawn(async move |this, cx| {
            let read = package.clone();
            let stores = cx
                .background_executor()
                .spawn(async move {
                    groups
                        .into_iter()
                        .filter_map(|g| Some((g, store_move::Stores::read(g, &read)?)))
                        .collect::<Vec<_>>()
                })
                .await;
            _ = this.update(cx, |p, cx| {
                if p.selected.as_deref() == Some(&package) {
                    p.stores = Some((package, stores));
                    cx.notify();
                }
            });
        })
        .detach();
    }

    /// Asks, then moves `p`'s data of `group` into its private store (`to_private`) or the
    /// shared one.
    fn confirm_store_move(
        &mut self,
        p: &Package,
        group: settings::Group,
        to_private: bool,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) {
        let Some(stores) = self
            .stores
            .as_ref()
            .filter(|(n, _)| *n == p.name)
            .and_then(|(_, s)| s.iter().find(|(g, _)| *g == group))
            .map(|(_, s)| s)
        else {
            return;
        };
        let this = cx.entity();
        let (name, label) = (p.name.clone(), p.label.clone());
        store_move::confirm(group, &p.label, stores, to_private, window, cx, move |cx| {
            let things = store_move::things(group);
            eprintln!("hub: moving {name}'s {things} (to private: {to_private})");
            let title = format!("Moving {label}'s {things}…");
            let to = if to_private { "private" } else { "shared" };
            let args = vec![
                store_move::command(group).into(),
                "move".into(),
                name.clone(),
                to.into(),
            ];
            this.update(cx, |p, cx| p.run_cli(title, args, cx));
        });
    }

    /// The Remove of `package`'s pinned shortcut `shortcut`.
    fn unpin(
        &mut self,
        package: &str,
        shortcut: &crate::pinned_shortcuts::Pinned,
        cx: &mut Context<Self>,
    ) {
        eprintln!("hub: {package}: removing a pinned shortcut");
        self.run_cli(
            format!("Removing {} from your app menu…", shortcut.label),
            vec![
                "pinned-shortcuts".into(),
                package.to_owned(),
                "remove".into(),
                shortcut.id.clone(),
            ],
            cx,
        );
    }

    fn read_links(&mut self, package: &str) {
        self.links = crate::open_by_default::Links::read(&self.prefix, package, &self.packages);
    }

    /// "Check again": asks the sites of all of `package`'s domains again.
    fn check_links(&mut self, package: &str, cx: &mut Context<Self>) {
        if self.running() {
            return;
        }
        let app_dir = self.prefix.app_dir(package);
        if let Err(e) = crate::open_by_default::make_due(&app_dir) {
            eprintln!("hub: {package}: marking its domains due failed: {e}");
        }
        eprintln!("hub: {package}: checking its links");
        let label = self
            .packages
            .iter()
            .find(|p| p.name == package)
            .map_or(package, |p| p.label.as_str())
            .to_owned();
        self.run_cli(
            format!("Checking the links of {label}…"),
            vec!["verify-links".into(), package.to_owned()],
            cx,
        );
    }

    /// Back to the list from an app's page, or from the install prompt (cancelling it);
    /// whether either was open.
    pub fn show_list(&mut self, cx: &mut Context<Self>) -> bool {
        if self.prompt.is_some() {
            self.cancel_prompt(cx);
            return true;
        }
        let open = self.selected.take().is_some();
        if open {
            eprintln!("hub: app list");
            cx.notify();
        }
        open
    }

    fn kind(&self, p: &Package) -> Kind {
        kind(
            paths::desktop_entry(&p.name).is_file(),
            p.installer.as_deref(),
            &self.packages,
        )
    }

    fn set_packages(&mut self, packages: Vec<Package>, cx: &mut Context<Self>) {
        eprintln!("hub: packages.list reloaded ({} apps)", packages.len());
        self.native = native_code(&self.prefix, &packages);
        self.packages = packages;
        if let Some(package) = self.selected.clone() {
            self.read_links(&package);
            self.read_protection(&package);
        }
        self.refresh_runs(cx);
        cx.notify();
    }

    fn refresh_runs(&mut self, cx: &mut Context<Self>) {
        if self
            .runs
            .refresh(self.packages.iter().map(|p| p.name.as_str()))
        {
            self.read_unsandboxed();
            cx.notify();
        }
    }

    /// Launches `package` (or brings it forward when it runs), following the launch until
    /// its window is up or it ends.
    fn launch(&mut self, package: &str, cx: &mut Context<Self>) {
        if self.runs.state(package) == State::Launching {
            return;
        }
        let started = SystemTime::now();
        let events = self.runs.launch(package);
        cx.notify();
        let package = package.to_owned();
        cx.spawn(async move |this, cx| {
            while let Ok(event) = events.recv().await {
                let updated = this.update(cx, |p, cx| {
                    if p.runs.launched(&package, started, event) {
                        p.read_unsandboxed();
                        cx.notify();
                    }
                    p.request_key_editor(&package, cx);
                });
                if updated.is_err() {
                    break;
                }
            }
        })
        .detach();
    }

    /// Opens `package`'s key mapping editor in its own window: starts the app (or brings it
    /// forward), then asks it for the editor once its window is up.
    fn edit_key_mapping(&mut self, package: &str, cx: &mut Context<Self>) {
        eprintln!("hub: {package} edit key mapping");
        self.edit_keys = Some(package.to_owned());
        self.launch(package, cx);
    }

    /// Asks `package`, now that its launch is over, for its key mapping editor if that is
    /// what it was launched for: the running app sees the request in its settings change
    /// (`key_edit`) and opens the editor over its window. Nothing is asked of an app that
    /// did not come up.
    fn request_key_editor(&mut self, package: &str, cx: &mut Context<Self>) {
        let state = self.runs.state(package);
        if state == State::Launching || self.edit_keys.as_deref() != Some(package) {
            return;
        }
        self.edit_keys = None;
        if state != State::Running {
            return;
        }
        let now = SystemTime::now()
            .duration_since(SystemTime::UNIX_EPOCH)
            .map_or(1, |d| d.as_millis() as u64);
        eprintln!("hub: {package} key mapping editor asked");
        let owned = package.to_owned();
        self.prefs.update(cx, |p, cx| {
            p.edit_permissions(cx, |ps| ps.apps.entry(owned).or_default().key_edit = now)
        });
    }

    /// Shows the part of `p`'s log about its crash in the output card.
    fn show_crash_log(&mut self, p: &Package, cx: &mut Context<Self>) {
        let path = self.prefix.log_file(&p.name);
        eprintln!("hub: {} crash log", p.name);
        self.output = Some(Output {
            title: format!("{}'s last run", p.label).into(),
            outcome: Outcome::Failed,
            status: Some(paths::tilde(&path).into()),
            log: running::crash_log(&self.prefix, &p.name, 200),
            opens: None,
        });
        cx.notify();
    }

    /// Runs `droiduin <args>`, showing `title` (what is happening, in words) meanwhile, then
    /// "Done." (with its warnings, such as code an install could not translate) or, when it
    /// fails, the command's whole output so the user can see why.
    fn run_cli(&mut self, title: String, args: Vec<String>, cx: &mut Context<Self>) {
        if self.running() {
            return;
        }
        self.output = Some(Output {
            title: title.into(),
            outcome: Outcome::Running,
            status: None,
            log: Vec::new(),
            opens: None,
        });
        cx.notify();
        let (tx, rx) = async_channel::bounded::<(Outcome, String, Vec<SharedString>)>(1);
        std::thread::spawn(move || {
            let mut lines = Vec::new();
            let result = (|| {
                let (reader, writer) = std::io::pipe()?;
                let mut child = Command::new(paths::droiduin())
                    .args(&args)
                    .stdin(Stdio::null())
                    .stdout(writer.try_clone()?)
                    .stderr(writer)
                    .spawn()?;
                for line in BufReader::new(reader).lines() {
                    lines.push(SharedString::from(line?));
                }
                child.wait()
            })();
            let (outcome, logged, shown) = match result {
                Ok(status) if status.success() => {
                    // Warnings stay (code that could not be translated); the rest goes.
                    lines.retain(|l| l.starts_with("droiduin: warning:"));
                    match lines.is_empty() {
                        true => (Outcome::Done, "done".into(), "Done.".into()),
                        false => (
                            Outcome::Done,
                            format!("done, {} warning line(s)", lines.len()),
                            "Done, with warnings.".into(),
                        ),
                    }
                }
                Ok(status) => (
                    Outcome::Failed,
                    format!("failed: {status}"),
                    format!("Failed ({status})."),
                ),
                Err(e) => (
                    Outcome::Failed,
                    format!("failed: {e}"),
                    format!("Failed: {e}"),
                ),
            };
            eprintln!("hub: droiduin {}: {logged}", args[0]);
            _ = tx.send_blocking((outcome, shown, lines));
        });
        cx.spawn(async move |this, cx| {
            let Ok((outcome, shown, lines)) = rx.recv().await else {
                return;
            };
            _ = this.update(cx, |p, cx| {
                // A check of links changed the open app's domain states; a Remove its
                // pinned shortcuts.
                if let Some(package) = p.selected.clone() {
                    p.read_links(&package);
                    p.pinned = crate::pinned_shortcuts::read(&package);
                    p.read_stores(&package, cx);
                }
                if let Some(uses) = p.uninstalling.take()
                    && outcome == Outcome::Done
                {
                    p.released = released(&p.prefix, &uses);
                }
                if let Some(out) = &mut p.output {
                    out.outcome = outcome;
                    out.status = Some(shown.into());
                    out.log = lines;
                }
                p.next_prompt(cx);
                cx.notify();
            });
        })
        .detach();
    }

    fn running(&self) -> bool {
        self.output
            .as_ref()
            .is_some_and(|o| o.outcome == Outcome::Running)
    }

    fn pick_and_install(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let picked = cx.prompt_for_paths(PathPromptOptions {
            files: true,
            directories: false,
            multiple: false,
            prompt: Some("Install".into()),
        });
        cx.spawn_in(window, async move |this, cx| {
            let Ok(Ok(Some(paths))) = picked.await else {
                return;
            };
            let Some(apk) = paths.into_iter().next() else {
                return;
            };
            _ = this.update(cx, |p, cx| p.install_apk(&apk, cx));
        })
        .detach();
    }

    /// Asks before installing `apk` (`install_prompt`): at once, or after the prompts and
    /// the install before it.
    pub fn install_apk(&mut self, apk: &Path, cx: &mut Context<Self>) {
        self.queued.push_back(apk.to_owned());
        self.next_prompt(cx);
    }

    /// Shows the next waiting APK's prompt, unless one shows or an install runs.
    fn next_prompt(&mut self, cx: &mut Context<Self>) {
        if self.prompt.is_some() || self.running() {
            return;
        }
        let Some(apk) = self.queued.pop_front() else {
            return;
        };
        eprintln!("hub: install prompt {}", apk.display());
        self.prompt = Some(Prompt::start(apk, cx));
        cx.notify();
    }

    /// `droiduin inspect` has read the prompt's APK.
    pub fn prompt_read(&mut self, state: install_prompt::State, cx: &mut Context<Self>) {
        let Some(prompt) = &mut self.prompt else {
            return;
        };
        match &state {
            install_prompt::State::Ready(info) => eprintln!(
                "hub: install prompt: {} {} {:?}, native code {:?}{}",
                info.package,
                info.version_name,
                info.change(),
                info.native_code,
                info.refused
                    .as_ref()
                    .map_or(String::new(), |r| format!(", refused: {r}"))
                    + &info.notes()
            ),
            install_prompt::State::Failed(why) => eprintln!("hub: install prompt failed: {why}"),
            install_prompt::State::Reading => {}
        }
        prompt.state = state;
        cx.notify();
    }

    pub fn cancel_prompt(&mut self, cx: &mut Context<Self>) {
        if let Some(prompt) = self.prompt.take() {
            eprintln!("hub: install cancelled: {}", prompt.file_name());
            cx.notify();
        }
        self.next_prompt(cx);
    }

    /// Install (or a risk's Continue… and final confirmation), on the prompt: its next step,
    /// then `droiduin install` for its APK.
    pub fn confirm_prompt(&mut self, window: &mut Window, cx: &mut Context<Self>) {
        let Some(args) = self.prompt.as_mut().and_then(|p| p.advance(window, cx)) else {
            cx.notify();
            return;
        };
        let Some(prompt) = self.prompt.take() else {
            return;
        };
        let install_prompt::State::Ready(info) = &prompt.state else {
            return;
        };
        let opens = info.launchable.then(|| info.package.clone());
        eprintln!("hub: install confirmed: {}", prompt.file_name());
        self.selected = None;
        self.run_cli(format!("Installing {}…", prompt.file_name()), args, cx);
        if let Some(out) = &mut self.output {
            out.opens = opens;
        }
    }

    fn confirm_uninstall(
        &mut self,
        p: &Package,
        add_on: bool,
        window: &mut Window,
        cx: &mut Context<Self>,
    ) {
        let this = cx.entity();
        let keep_data = Rc::new(Cell::new(false));
        let (name, label) = (p.name.clone(), p.label.clone());
        let what = match add_on {
            true => "Removes the add-on.",
            false => "Removes the app and its entry in your app menu.",
        };
        // Taken while its answers stand: the uninstall forgets them.
        let uses = self.prefs.read(cx).permissions().shared_store_uses(
            &p.name,
            system::index::Index::read(&self.prefix.app_dir(&p.name)).uses,
        );
        window.open_alert_dialog(cx, move |alert, _, _| {
            let (this, keep_data, name) = (this.clone(), keep_data.clone(), name.clone());
            let (label, uses) = (label.clone(), uses.clone());
            let keep = keep_data.clone();
            alert
                .title(format!("Uninstall {label}?"))
                .description(what)
                .confirm()
                .ok_text("Uninstall")
                .ok_variant(ButtonVariant::Danger)
                .child(
                    Checkbox::new("keep-data")
                        .label("Keep app data")
                        .checked(keep.get())
                        .on_click(move |checked, window, _| {
                            keep.set(*checked);
                            window.refresh();
                        }),
                )
                .on_ok(move |_, _, cx| {
                    let mut args = vec!["uninstall".to_owned()];
                    if keep_data.get() {
                        args.push("--keep-data".into());
                    }
                    args.push(name.clone());
                    let title = format!("Uninstalling {label}…");
                    this.update(cx, |p, cx| {
                        p.run_cli(title, args, cx);
                        p.uninstalling = p.running().then(|| uses.clone());
                    });
                    true
                })
        });
    }

    fn confirm_clear_data(&mut self, p: &Package, window: &mut Window, cx: &mut Context<Self>) {
        // The name comes from packages.list; never let it leave data/data.
        if p.name.contains('/') || p.name.starts_with('.') {
            return;
        }
        let this = cx.entity();
        let (name, label) = (p.name.clone(), p.label.clone());
        window.open_alert_dialog(cx, move |alert, _, _| {
            let (this, name, label) = (this.clone(), name.clone(), label.clone());
            alert
                .title(format!("Clear {label}'s data?"))
                .description(
                    "Deletes the app's files, databases and settings. This can't be undone.",
                )
                .confirm()
                .ok_text("Clear data")
                .ok_variant(ButtonVariant::Danger)
                .on_ok(move |_, _, cx| {
                    // Through the CLI, which force stops the app first as Android does.
                    let title = format!("Clearing {label}'s data…");
                    let args = vec!["clear-data".to_owned(), name.clone()];
                    this.update(cx, |p, cx| p.run_cli(title, args, cx));
                    true
                })
        });
    }

    /// Asks before force stopping `p` (`droiduin stop`).
    fn confirm_force_stop(&mut self, p: &Package, window: &mut Window, cx: &mut Context<Self>) {
        let this = cx.entity();
        let (name, label) = (p.name.clone(), p.label.clone());
        window.open_alert_dialog(cx, move |alert, _, _| {
            let (this, name, label) = (this.clone(), name.clone(), label.clone());
            alert
                .title(format!("Force stop {label}?"))
                .description(
                    "Ends the app and all its processes now, even if it isn't responding. \
                     Anything it hasn't saved is lost.",
                )
                .confirm()
                .ok_text("Force stop")
                .ok_variant(ButtonVariant::Danger)
                .on_ok(move |_, _, cx| {
                    eprintln!("hub: force stopping {name}");
                    let title = format!("Stopping {label}…");
                    let args = vec!["stop".to_owned(), name.clone()];
                    this.update(cx, |p, cx| p.run_cli(title, args, cx));
                    true
                })
        });
    }

    /// The Force stop button of a running or launching app, else none.
    fn force_stop_button(&self, p: &Package, cx: &mut Context<Self>) -> Option<Button> {
        if !matches!(self.runs.state(&p.name), State::Running | State::Launching) {
            return None;
        }
        let stopped = p.clone();
        Some(
            Button::new(SharedString::from(format!("force-stop-{}", p.name)))
                .icon(Icon::new(Lucide::CircleX))
                .label("Force stop")
                .outline()
                .disabled(self.running())
                .accessibility_label(format!("Force stop {}", p.label))
                .on_click(cx.listener(move |this, _, window, cx| {
                    this.confirm_force_stop(&stopped, window, cx)
                })),
        )
    }

    /// The Launch button of an app (add-ons have nothing to launch): "Launching…" until
    /// its window is up, "Show" while it runs.
    fn launch_button(&self, p: &Package, cx: &mut Context<Self>) -> Button {
        let launch = p.name.clone();
        let button = Button::new(SharedString::from(format!("launch-{}", p.name)));
        let button = match self.runs.state(&p.name) {
            State::Launching => button.label("Launching…").loading(true).disabled(true),
            State::Running => button
                .icon(Icon::new(Lucide::WindowRestore))
                .label("Show")
                .accessibility_label(format!("Show {}", p.label)),
            _ => button
                .icon(IconName::Play)
                .label("Launch")
                .accessibility_label(format!("Launch {}", p.label)),
        };
        button.on_click(cx.listener(move |this, _, _, cx| {
            // Not the list row's click, which opens the app's page.
            cx.stop_propagation();
            this.launch(&launch, cx)
        }))
    }

    /// `p`'s icon at `size` px with its run state on the corner, as the list and the grid
    /// show it: a green badge with a play mark while it runs, a red one with "!" when it
    /// crashed, an amber one when its last run refused to start it. Its tooltip, accessible
    /// name and description say which (and why).
    fn state_icon(&self, p: &Package, size: f32, cx: &App) -> gpui::Div {
        let theme = cx.theme();
        let badge = match self.runs.state(&p.name) {
            State::Running => Some((
                theme.success,
                theme.success_foreground,
                Icon::new(IconName::Play).size(px(8.)).into_any_element(),
                SharedString::from("Running"),
                None,
            )),
            State::Crashed(crash) => {
                let ((bg, fg), why) = match crash.not_started() {
                    Some(why) => ((theme.warning, theme.warning_foreground), why.into()),
                    None => ((theme.danger, theme.danger_foreground), crash.why.clone()),
                };
                Some((
                    bg,
                    fg,
                    div().font_bold().child("!").into_any_element(),
                    SharedString::from(crash.label()),
                    Some((SharedString::from(short(&crash.summary(), 140)), why)),
                ))
            }
            _ => None,
        };
        let ring = theme.background;
        div()
            .relative()
            .flex_shrink_0()
            .child(AppIcon::new(&p.name, &p.label, size))
            .when_some(badge, |d, (bg, fg, mark, name, why)| {
                let tip = why.as_ref().map_or(name.clone(), |(tip, _)| tip.clone());
                d.child(
                    div()
                        .id(SharedString::from(format!("state-{}", p.name)))
                        .absolute()
                        .right(px(-5.))
                        .bottom(px(-5.))
                        .size(px(18.))
                        .rounded_full()
                        .border_2()
                        .border_color(ring)
                        .bg(bg)
                        .text_color(fg)
                        .text_size(px(11.))
                        .flex()
                        .items_center()
                        .justify_center()
                        .child(mark)
                        .role(gpui::accesskit::Role::Image)
                        .aria_label(name)
                        .when_some(why, |d, (_, why)| d.aria_description(why))
                        .tooltip(move |window, cx| Tooltip::new(tip.clone()).build(window, cx)),
                )
            })
    }

    /// The protection libraries `package`'s install recorded, for its page.
    fn read_protection(&mut self, package: &str) {
        self.protection = prefix::protection::installed(&self.prefix.app_dir(package));
        if !self.protection.is_empty() {
            eprintln!("hub: {package} protection: {}", self.protection.join(", "));
        }
    }

    /// Whether the app whose page is open runs outside the sandbox, for its page's badge.
    fn read_unsandboxed(&mut self) {
        self.unsandboxed = self
            .selected
            .as_deref()
            .is_some_and(|p| crate::monitor::runs_unsandboxed(&self.prefix, p));
    }

    /// What `p`'s native code runs as, as its install recorded.
    fn native_code(&self, p: &Package) -> NativeCode {
        self.native
            .get(&p.name)
            .copied()
            .unwrap_or(NativeCode::None)
    }

    /// The tag after an app's name on its page: Running, Crashed or Didn't start.
    fn state_tag(&self, p: &Package) -> Option<Tag> {
        match self.runs.state(&p.name) {
            State::Running => Some(Tag::success().small().child("Running")),
            State::Crashed(crash) => Some(
                match crash.not_started() {
                    Some(_) => Tag::warning(),
                    None => Tag::danger(),
                }
                .small()
                .child(crash.label()),
            ),
            _ => None,
        }
    }

    /// Why `p`'s last run crashed, with buttons to see its log when the log file is that
    /// run's; or why it didn't start, with a button to its Full access switch (the log
    /// then holds only that refusal).
    fn crash_card(&self, p: &Package, cx: &mut Context<Self>) -> Option<Card> {
        let State::Crashed(crash) = self.runs.state(&p.name) else {
            return None;
        };
        let refused = crash.not_started().is_some();
        let log = self.prefix.log_file(&p.name);
        let has_log = !refused && crash.log == RunLog::Kept && log.is_file();
        let shown = p.clone();
        let buttons = h_flex()
            .gap_2()
            .when(refused, |d| {
                d.child(
                    Button::new("show-full-access")
                        .label("Show Full access")
                        .small()
                        .outline()
                        .on_click(cx.listener(|this, _, window, _| {
                            eprintln!("hub: apps: showing Full access");
                            this.reveal_access.set(true);
                            window.refresh();
                        })),
                )
            })
            .when(has_log, |d| {
                d.child(
                    Button::new("crash-log")
                        .label("View log")
                        .small()
                        .outline()
                        .on_click(
                            cx.listener(move |this, _, _, cx| this.show_crash_log(&shown, cx)),
                        ),
                )
                .child(
                    Button::new("crash-log-open")
                        .icon(Icon::new(Lucide::ExternalLink))
                        .small()
                        .ghost()
                        .accessibility_label("Open the log file")
                        .tooltip("Open the log file")
                        .on_click(move |_, _, cx| cx.open_with_system(&log)),
                )
            });
        Some(
            Card::new().child(
                Row::new(crash.title())
                    .leading(Icon::new(Lucide::TriangleAlert).text_color(match refused {
                        true => cx.theme().warning,
                        false => cx.theme().danger,
                    }))
                    .description(crash_note(&crash, &p.name))
                    .control(buttons),
            ),
        )
    }

    /// One app in the list: a click anywhere on it opens its page.
    fn list_row(&self, p: &Package, kind: &Kind, cx: &mut Context<Self>) -> impl IntoElement {
        let (open, open_too) = (p.name.clone(), p.name.clone());
        h_flex()
            .id(SharedString::from(format!("app-{}", p.name)))
            .px_4()
            .py_3()
            .gap_3()
            .hover(|d| d.bg(cx.theme().list_hover))
            .on_click(cx.listener(move |this, _, _, cx| this.open(&open, cx)))
            .child(self.state_icon(p, 40., cx))
            .child(
                v_flex()
                    .flex_1()
                    .min_w_0()
                    .gap_0p5()
                    .child(
                        h_flex()
                            .gap_2()
                            .child(
                                div()
                                    .min_w_0()
                                    .truncate()
                                    .font_medium()
                                    .child(p.label.clone()),
                            )
                            .when(*kind != Kind::App && component(p).is_none(), |d| {
                                d.child(add_on_tag())
                            })
                            .when(component(p).is_some(), |d| d.child(component_tag()))
                            .children(crate::native_code::tag(self.native_code(p))),
                    )
                    .child(ui::muted(details(p, kind), cx).truncate()),
            )
            .when(*kind == Kind::App, |d| {
                d.child(self.launch_button(p, cx).small().outline())
            })
            .child(
                Button::new(SharedString::from(format!("open-{}", p.name)))
                    .icon(Icon::new(Lucide::ChevronRight))
                    .small()
                    .ghost()
                    .accessibility_label(format!("{} settings", p.label))
                    .tooltip("Settings")
                    .on_click(cx.listener(move |this, _, _, cx| this.open(&open_too, cx))),
            )
    }

    /// One app in the grid: a card with its icon (and run state, see [`Self::state_icon`]),
    /// name, version and package name, and its Launch button, or for a package that has
    /// nothing to launch, what it is (Add-on or Component).
    fn grid_tile(&self, p: &Package, kind: &Kind, cx: &mut Context<Self>) -> impl IntoElement {
        let open = p.name.clone();
        let theme = cx.theme();
        let line = |text: String| {
            div()
                .w_full()
                .text_center()
                .text_xs()
                .text_color(theme.muted_foreground)
                .truncate()
                .child(text)
        };
        let version = match (*kind == Kind::App, component(p).is_some()) {
            // A component's app (microG's) has its Launch button in the tag's place.
            (true, true) => format!("Component · {}", p.version_name),
            _ => format!("Version {}", p.version_name),
        };
        v_flex()
            .id(SharedString::from(format!("app-{}", p.name)))
            .w(GRID_TILE)
            .h(px(196.))
            .p_3()
            .gap_1()
            .items_center()
            .border_1()
            .border_color(theme.border)
            .rounded(theme.radius_lg)
            .bg(theme.background)
            .hover(|d| d.bg(theme.list_hover))
            .on_click(cx.listener(move |this, _, _, cx| this.open(&open, cx)))
            .relative()
            .children(
                crate::native_code::tag(self.native_code(p))
                    .map(|tag| div().absolute().top_2().right_2().child(tag)),
            )
            .child(div().pb_1().child(self.state_icon(p, 48., cx)))
            .child(
                div()
                    .w_full()
                    .text_center()
                    .text_sm()
                    .font_medium()
                    .line_clamp(2)
                    .child(p.label.clone()),
            )
            .child(line(version))
            .child(line(p.name.clone()))
            .child(div().flex_1())
            .map(|d| match (kind, component(p)) {
                (Kind::App, _) => d.child(self.launch_button(p, cx).small().outline()),
                (_, Some(_)) => d.child(component_tag()),
                _ => d.child(add_on_tag()),
            })
    }

    /// The list's filter, order and view controls.
    fn list_options(&self, cx: &mut Context<Self>) -> impl IntoElement {
        let store = self.prefs.read(cx).store();
        let (filter, sort, view) = (Filter::read(store), Sort::read(store), View::read(store));
        let prefs = self.prefs.clone();
        let set = move |cx: &mut gpui::App, edit: Box<dyn FnOnce(&mut settings::Store)>| {
            prefs.update(cx, |p, cx| p.edit(cx, edit));
        };
        let (set_filter, set_sort, set_view) = (set.clone(), set.clone(), set);
        let view_button = |v: View, icon: Lucide| {
            Button::new(SharedString::from(format!("apps-view-{}", v.key())))
                .icon(Icon::new(icon))
                .accessibility_label(format!("{} view", v.label()))
                .tooltip(v.label())
                .selected(view == v)
                .map(|b| match view == v {
                    true => b.primary(),
                    false => b.outline(),
                })
        };
        h_flex()
            .gap_3()
            .flex_wrap()
            .child(ui::segmented(
                "apps-filter",
                Filter::ALL.iter().map(|f| (f.key(), f.label())),
                Some(filter.index()),
                move |i, _, cx| {
                    let f = Filter::ALL[i];
                    eprintln!("hub: apps: filter = {}", f.key());
                    set_filter(cx, Box::new(move |s| f.write(s)));
                },
            ))
            .child(div().flex_1())
            .child(
                h_flex()
                    .gap_2()
                    .child(ui::muted("Sort by", cx))
                    .child(ui::menu_button(
                        "apps-sort",
                        "Sort by",
                        Sort::ALL.iter().map(|s| s.label().into()).collect(),
                        sort.index(),
                        move |i, _, cx| {
                            let s = Sort::ALL[i];
                            eprintln!("hub: apps: sort = {}", s.key());
                            set_sort(cx, Box::new(move |st| s.write(st)));
                        },
                    )),
            )
            .child(
                ButtonGroup::new("apps-view")
                    .small()
                    .child(view_button(View::List, Lucide::LayoutList))
                    .child(view_button(View::Grid, Lucide::LayoutGrid))
                    .on_click(move |clicked: &Vec<usize>, _, cx| {
                        if let Some(&i) = clicked.first() {
                            let v = View::ALL[i];
                            eprintln!("hub: apps: view = {}", v.key());
                            set_view(cx, Box::new(move |s| v.write(s)));
                        }
                    }),
            )
    }

    fn list(&self, cx: &mut Context<Self>) -> Page {
        let query = self.search.read(cx).value();
        let store = self.prefs.read(cx).store();
        let (filter, sort, view) = (Filter::read(store), Sort::read(store), View::read(store));
        let shown: Vec<(&Package, Kind)> = self
            .packages
            .iter()
            .filter(|p| matches(p, &query))
            .map(|p| (p, self.kind(p)))
            .filter(|(p, kind)| filter.shows(*kind == Kind::App, component(p).is_some()))
            .collect();
        let mut order: Vec<app_list::Entry> = shown
            .iter()
            .map(|(p, _)| app_list::Entry {
                label: &p.label,
                package: &p.name,
                last_used: match sort {
                    Sort::Recent => {
                        let running =
                            matches!(self.runs.state(&p.name), State::Running | State::Launching);
                        app_list::last_used(&self.prefix, &p.name, running)
                    }
                    _ => None,
                },
            })
            .collect();
        sort.order(&mut order);
        let ordered: Vec<&(&Package, Kind)> = order
            .iter()
            .filter_map(|e| shown.iter().find(|(p, _)| p.name == e.package))
            .collect();
        let listed = ordered
            .iter()
            .map(|(p, _)| p.name.as_str())
            .collect::<Vec<_>>()
            .join(" ");
        if *self.listed.borrow() != listed {
            eprintln!("hub: apps: listed {listed}");
            *self.listed.borrow_mut() = listed;
        }
        let list = if ordered.is_empty() {
            Card::new()
                .child(ui::empty(
                    Lucide::LayoutGrid,
                    match (self.packages.is_empty(), query.is_empty(), filter) {
                        (true, ..) => "No apps installed yet. Install an APK to get started.",
                        (_, false, _) => "No apps match your search.",
                        (_, _, Filter::AddOns) => {
                            "No add-ons. Apps you allow to install other apps add them here."
                        }
                        (_, _, Filter::Components) => {
                            "No components installed. The Components page downloads them."
                        }
                        _ => "No apps installed.",
                    },
                    cx,
                ))
                .into_any_element()
        } else {
            match view {
                View::List => Card::new()
                    .children(
                        ordered
                            .iter()
                            .map(|(p, kind)| self.list_row(p, kind, cx).into_any_element())
                            .collect::<Vec<_>>(),
                    )
                    .into_any_element(),
                View::Grid => h_flex()
                    .flex_wrap()
                    .gap_3()
                    .children(
                        ordered
                            .iter()
                            .map(|(p, kind)| self.grid_tile(p, kind, cx).into_any_element())
                            .collect::<Vec<_>>(),
                    )
                    .into_any_element(),
            }
        };
        Page::new("apps-page", "Apps")
            .description("Android apps installed in Droiduin.")
            .action(
                Button::new("install")
                    .icon(IconName::Plus)
                    .label("Install APK…")
                    .primary()
                    .loading(self.running())
                    .on_click(cx.listener(|this, _, window, cx| this.pick_and_install(window, cx))),
            )
            .children(self.output_card(cx))
            .children(self.released_cards(cx))
            .child(
                v_flex()
                    .gap_3()
                    .child(Input::new(&self.search).cleanable(true))
                    .child(self.list_options(cx))
                    .child(list),
            )
    }

    /// `p`'s page: its settings, grouped.
    fn app_page(&self, p: &Package, kind: Kind, cx: &mut Context<Self>) -> Page {
        let add_on = kind != Kind::App;
        let (clear, uninstall) = (p.clone(), p.clone());
        Page::new(
            SharedString::from(format!("app-page-{}", p.name)),
            p.label.clone(),
        )
        .scroll(&self.page_scroll)
        .back(
            Button::new("back")
                .icon(Icon::new(Lucide::ArrowLeft))
                .label("Apps")
                .small()
                .ghost()
                .accessibility_label("Back to Apps")
                .tooltip("Back (Esc)")
                .on_click(cx.listener(|this, _, _, cx| _ = this.show_list(cx))),
        )
        .icon(AppIcon::new(&p.name, &p.label, 56.))
        .tag(
            h_flex()
                .flex_shrink_0()
                .gap_2()
                .when(add_on && component(p).is_none(), |d| d.child(add_on_tag()))
                .when(component(p).is_some(), |d| d.child(component_tag()))
                .children(crate::native_code::tag(self.native_code(p)))
                .children(sandbox::page_tag(
                    self.unsandboxed,
                    !add_on && self.prefs.read(cx).permissions().full_access(&p.name),
                ))
                .children(self.state_tag(p)),
        )
        .after_title(
            Clipboard::new(SharedString::from(format!("copy-name-{}", p.name)))
                .value(p.label.clone())
                .tooltip("Copy name")
                .accessibility_label("Copy name"),
        )
        .details(
            h_flex()
                .min_w_0()
                .gap_1()
                .child(ui::muted(p.name.clone(), cx).min_w_0().truncate())
                .child(
                    Clipboard::new(SharedString::from(format!("copy-package-{}", p.name)))
                        .value(p.name.clone())
                        .tooltip("Copy package name")
                        .accessibility_label("Copy package name"),
                )
                .child(
                    ui::muted(format!("·  {}", version(p, &kind)), cx)
                        .min_w_0()
                        .truncate(),
                ),
        )
        .when(!add_on, |page| {
            page.action(
                h_flex()
                    .gap_2()
                    .children(self.force_stop_button(p, cx))
                    .child(self.launch_button(p, cx).primary()),
            )
        })
        .children(self.crash_card(p, cx))
        .children(self.output_card(cx))
        .children(crate::protection::notice(
            "app-protection",
            &self.protection,
        ))
        .when(add_on, |page| {
            page.child(Alert::info(
                "add-on",
                "An add-on extends another app, which runs its code: it has nothing to \
                     launch and no access of its own to set.",
            ))
        })
        .children(self.permissions(p, add_on, cx))
        .when(!add_on, |page| {
            let internet = crate::networking::declares_internet(&self.prefix.app_dir(&p.name));
            let logged = self.prefs.read(cx).permissions().activity_logged(&p.name);
            let package = p.name.clone();
            let activity = internet.then(|| {
                crate::networking::activity_row(
                    &p.name,
                    logged,
                    cx.listener(move |_, _, _, cx| cx.emit(ShowNetworkActivity(package.clone()))),
                )
            });
            page.child(
                ui::section("Special access", "Access beyond the usual permissions.", cx)
                    .relative()
                    .when(self.reveal_access.get(), |d| {
                        d.child(ui::reveal(
                            self.page_scroll.clone(),
                            self.reveal_access.clone(),
                        ))
                    })
                    .children(sandbox::status_note(&self.prefix))
                    .child(
                        Card::new()
                            .child(privacy::install_apps(&self.prefs, &p.name, cx))
                            .children(privacy::vpn(&self.prefs, &p.name, cx))
                            .children(crate::networking::access_row(
                                &self.prefs,
                                &p.name,
                                internet,
                                cx,
                            ))
                            .children(activity)
                            .child(sandbox::full_access(&self.prefs, &p.name, cx))
                            .child(crate::device::app_row(&self.prefs, &p.name, cx))
                            .child(privacy::background_activity(
                                &self.prefs,
                                &p.name,
                                p.installer.as_deref(),
                                cx,
                            )),
                    ),
            )
            .child(crate::language::section(
                &self.prefs,
                &p.name,
                &self.languages,
                cx,
            ))
            .child(crate::preferences::app_appearance(&self.prefs, &p.name, cx))
            .child(self.window_size.clone())
        })
        // Add-ons too: an add-on's activities open links.
        .children({
            let (package, owned) = (p.name.clone(), p.name.clone());
            crate::open_by_default::section(
                &self.prefs,
                &p.name,
                &self.links,
                &self.files,
                &self.packages,
                cx.listener(move |this, _, _, cx| this.check_links(&package, cx)),
                cx.listener(move |this, on: &bool, _, cx| {
                    eprintln!("hub: {owned} open supported files = {on}");
                    this.files = crate::open_by_default::Files::read(&owned, Some(*on));
                    cx.notify();
                }),
                cx,
            )
        })
        .children(crate::links::app_links(&p.name, &self.packages, cx))
        .children(documents::given(&self.prefs, &p.name, cx))
        .children({
            let rows = self
                .pinned
                .iter()
                .map(|shortcut| {
                    let (package, owned) = (p.name.clone(), shortcut.clone());
                    let remove =
                        cx.listener(move |this, _, _, cx| this.unpin(&package, &owned, cx));
                    (shortcut.clone(), remove)
                })
                .collect();
            crate::pinned_shortcuts::section(rows, cx)
        })
        .child(
            ui::section(
                "Storage and data",
                "The app's own files, and the app itself.",
                cx,
            )
            .child(
                Card::new()
                    .child(crate::native_code::row(self.native_code(p)))
                    .child(
                        Row::new("Clear data")
                            .description("Deletes the app's files, databases and settings.")
                            .control(
                                Button::new(SharedString::from(format!("clear-{}", p.name)))
                                    .label("Clear data…")
                                    .small()
                                    .outline()
                                    .on_click(cx.listener(move |this, _, window, cx| {
                                        this.confirm_clear_data(&clear, window, cx)
                                    })),
                            ),
                    )
                    .child(match component(p) {
                        Some(entry) => Row::new("Uninstall")
                            .description("Installed and removed on the Components page.")
                            .control(
                                Button::new(SharedString::from(format!("component-{}", p.name)))
                                    .label("Manage in Components")
                                    .small()
                                    .outline()
                                    .on_click(cx.listener(move |_, _, _, cx| {
                                        eprintln!("hub: apps: manage {entry} in Components");
                                        cx.emit(ShowComponent(entry));
                                    })),
                            ),
                        None => Row::new("Uninstall")
                            .description(match add_on {
                                true => "Removes the add-on.",
                                false => "Removes the app and its entry in your app menu.",
                            })
                            .control(
                                Button::new(SharedString::from(format!("uninstall-{}", p.name)))
                                    .label("Uninstall…")
                                    .small()
                                    .danger()
                                    .on_click(cx.listener(move |this, _, window, cx| {
                                        this.confirm_uninstall(&uninstall, add_on, window, cx)
                                    })),
                            ),
                    }),
            ),
        )
        .when(!add_on, |page| {
            page.child(
                ui::CollapsedSection::new(
                    format!("advanced-{}", p.name),
                    "Advanced",
                    "Settings few apps need.",
                )
                .child(
                    Card::new()
                        .child(self.touch_input(&p.name, cx))
                        .child(self.key_mapping(&p.name, cx))
                        .child(self.memory_limit(&p.name, cx))
                        .child(self.full_logs(&p.name, cx)),
                ),
            )
        })
    }

    /// The Touch input row of `package`: whether the primary mouse button is a finger.
    fn touch_input(&self, package: &str, cx: &mut Context<Self>) -> Row {
        const LABEL: &str = "Touch input";
        let on = self.prefs.read(cx).permissions().touch_input(package);
        let (prefs, owned) = (self.prefs.clone(), package.to_owned());
        let switch = Switch::new(SharedString::from(format!("touch-input-{package}")))
            .checked(on)
            .accessibility_label(LABEL)
            .on_click(move |on: &bool, _: &mut Window, cx: &mut App| {
                let on = *on;
                eprintln!("hub: {owned} touch input = {on}");
                prefs.update(cx, |p, cx| {
                    p.edit_permissions(cx, |ps| {
                        ps.apps.entry(owned.clone()).or_default().touch_input = on
                    })
                });
            });
        Row::new(LABEL)
            .description(
                "Mouse clicks act as finger taps and swipes. For games made for touchscreens.",
            )
            .control(switch)
    }

    /// The Key mapping row of `package`: whether its bound keys touch their points, with how
    /// many controls its layout has (taps, joysticks, the look, gestures). The keys
    /// are bound in the app's own window: from its title bar's menu, or from the Edit
    /// button here, which starts the app if need be and opens the editor over it (the way
    /// in for a window with the desktop's title bar).
    fn key_mapping(&self, package: &str, cx: &mut Context<Self>) -> Row {
        const LABEL: &str = "Key mapping";
        let (on, keys) = {
            let prefs = self.prefs.read(cx);
            let app = prefs.permissions().apps.get(package);
            (
                app.is_some_and(|a| a.key_mapping),
                app.and_then(|a| a.key_layout.as_ref())
                    .map_or(0, settings::KeyLayout::count),
            )
        };
        let (prefs, owned) = (self.prefs.clone(), package.to_owned());
        let switch = Switch::new(SharedString::from(format!("key-mapping-{package}")))
            .checked(on)
            .accessibility_label(LABEL)
            .on_click(move |on: &bool, _: &mut Window, cx: &mut App| {
                let on = *on;
                eprintln!("hub: {owned} key mapping = {on}");
                prefs.update(cx, |p, cx| {
                    p.edit_permissions(cx, |ps| {
                        ps.apps.entry(owned.clone()).or_default().key_mapping = on
                    })
                });
            });
        let bound = match keys {
            0 => "No keys bound yet: Edit opens the app with the editor over it.".to_owned(),
            1 => "1 control bound.".to_owned(),
            n => format!("{n} controls bound."),
        };
        let edit = package.to_owned();
        let edit = Button::new(SharedString::from(format!("edit-keys-{package}")))
            .label("Edit key mapping")
            .small()
            .outline()
            .disabled(self.runs.state(package) == State::Launching)
            .on_click(cx.listener(move |this, _, _, cx| this.edit_key_mapping(&edit, cx)));
        Row::new(LABEL)
            .description(format!(
                "Keyboard keys and controller buttons tap points of the app's window, keys or \
                 a controller stick move an on-screen joystick, the mouse looks around, and \
                 keys swipe, pinch or play a recorded macro. The window keeps the shape the \
                 keys were placed at. For games made for touchscreens. {bound}"
            ))
            .control(h_flex().gap_2().items_center().child(edit).child(switch))
    }

    /// The memory limit row of `package`: the choices this machine allows.
    fn memory_limit(&self, package: &str, cx: &mut Context<Self>) -> Row {
        use settings::heap;
        const LABEL: &str = "Memory limit";
        let chosen = self.prefs.read(cx).permissions().max_heap(package);
        let current = heap::limit(chosen, self.ram_mb);
        let choices: Vec<u32> = heap::choices(self.ram_mb).collect();
        let labels = choices
            .iter()
            .map(|&mb| match mb == heap::DEFAULT_MB {
                true => format!("{} (default)", heap::label(mb)).into(),
                false => heap::label(mb).into(),
            })
            .collect();
        let selected = choices.iter().position(|&mb| mb == current).unwrap_or(0);
        let (prefs, owned) = (self.prefs.clone(), package.to_owned());
        Row::new(LABEL)
            .description(
                "How much memory the app may use for its data. Raise it only if the app runs \
                 out of memory. Takes effect the next time the app starts.",
            )
            .control(ui::menu_button(
                SharedString::from(format!("memory-limit-{package}")),
                LABEL,
                labels,
                selected,
                move |i, _, cx| {
                    let mb = choices[i];
                    eprintln!("hub: {owned} memory limit = {mb} MB");
                    prefs.update(cx, |p, cx| {
                        p.edit_permissions(cx, |ps| ps.set_max_heap(&owned, mb))
                    });
                },
            ))
    }

    /// The Full logs row of `package`: its own switch, locked on while the one for all apps
    /// is.
    fn full_logs(&self, package: &str, cx: &mut Context<Self>) -> Row {
        let p = self.prefs.read(cx);
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |d| d.as_secs());
        let by_all = settings::full_logs_on(p.store().full_logs_until(), now);
        let (prefs, owned) = (self.prefs.clone(), package.to_owned());
        ui::full_logs_row(
            SharedString::from(format!("full-logs-{package}")),
            ui::FullLogsFor::App { by_all },
            p.permissions().full_logs_until(package),
            p.effective().time_format,
            move |until, cx| {
                eprintln!("hub: {owned} full logs until {until:?}");
                prefs.update(cx, |p, cx| {
                    p.edit_permissions(cx, |ps| ps.set_full_logs_until(&owned, until))
                });
            },
        )
    }

    /// `p`'s declared permission groups, each with its answer; for an add-on, only when it
    /// declares some.
    fn permissions(&self, p: &Package, add_on: bool, cx: &mut Context<Self>) -> Option<gpui::Div> {
        let perms = self.prefs.read(cx).permissions();
        let app = perms.apps.get(&p.name).cloned().unwrap_or_default();
        if add_on && app.declared.is_empty() {
            return None;
        }
        let default = perms.new_requests;
        let access = self.access.apps.get(&p.name);
        let play_services = privacy::play_services_installed(&self.packages);
        let card = if app.declared.is_empty() {
            Card::new().child(ui::block(ui::muted(
                "No permissions recorded yet. They appear once the app has run.",
                cx,
            )))
        } else {
            Card::new().children(app.declared.iter().map(|&group| {
                let grant = app.grants.get(&group).copied();
                let used = access
                    .and_then(|a| a.get(&group))
                    .map(|&ms| privacy::last_access(group, ms));
                let play = privacy::play_services_note(perms, play_services, &p.name, group, grant);
                let note = match (grant, used, play) {
                    (None, _, _) => Some(privacy::not_asked(group, default)),
                    (_, Some(used), Some(play)) => Some(format!("{used} {play}")),
                    (_, used, play) => used.or(play.map(Into::into)),
                };
                Row::new(group.label())
                    .description_opt(note)
                    .control(privacy::grant_choice(&self.prefs, &p.name, group, grant))
            }))
        };
        let moves: Vec<_> = self
            .stores
            .iter()
            .filter(|(name, _)| *name == p.name)
            .flat_map(|(_, stores)| stores)
            .filter_map(|(group, stores)| {
                let (this, package, group) = (cx.entity(), p.clone(), *group);
                store_move::card(group, &p.name, stores, move |to_private, window, cx| {
                    this.update(cx, |page, cx| {
                        page.confirm_store_move(&package, group, to_private, window, cx)
                    })
                })
            })
            .collect();
        Some(
            ui::section(
                "Permissions",
                "What the app may use. Allowed privately, it sees made-up data instead of yours.",
                cx,
            )
            .child(card)
            .children(moves),
        )
    }

    /// A card for each storage no app uses since an uninstall: Keep, or Remove (it and its
    /// data, `droiduin uninstall`).
    fn released_cards(&self, cx: &mut Context<Self>) -> Vec<impl IntoElement + use<>> {
        let mut cards = Vec::new();
        for (name, label, kept) in &self.released {
            let (keep, remove) = (name.clone(), name.clone());
            let label = label.clone();
            cards.push(
                Card::new().child(
                    h_flex()
                        .px_4()
                        .py_3()
                        .gap_3()
                        .child(
                            v_flex()
                                .flex_1()
                                .min_w_0()
                                .gap_0p5()
                                .child(
                                    div()
                                        .text_sm()
                                        .font_medium()
                                        .child(format!("No app uses {label} any more")),
                                )
                                .child(ui::muted(
                                    format!(
                                        "{kept} Keep it for apps you install later, or remove \
                                         it and its data."
                                    ),
                                    cx,
                                )),
                        )
                        .child(
                            Button::new(SharedString::from(format!("keep-{name}")))
                                .label("Keep")
                                .small()
                                .outline()
                                .on_click(cx.listener(move |this, _, _, cx| {
                                    this.released.retain(|(n, ..)| *n != keep);
                                    cx.notify();
                                })),
                        )
                        .child(
                            Button::new(SharedString::from(format!("remove-{name}")))
                                .label("Remove")
                                .small()
                                .with_variant(ButtonVariant::Danger)
                                .disabled(self.running())
                                .on_click(cx.listener(move |this, _, _, cx| {
                                    this.released.retain(|(n, ..)| *n != remove);
                                    let title = format!("Removing {label}…");
                                    this.run_cli(
                                        title,
                                        vec!["uninstall".into(), remove.clone()],
                                        cx,
                                    );
                                })),
                        ),
                ),
            );
        }
        cards
    }

    /// The last command's output, as a card with a button to dismiss it.
    fn output_card(&self, cx: &mut Context<Self>) -> Option<impl IntoElement + use<>> {
        let out = self.output.as_ref()?;
        let theme = cx.theme();
        let icon = match out.outcome {
            Outcome::Running => Spinner::new().small().into_any_element(),
            Outcome::Done => Icon::new(Lucide::CircleCheck)
                .small()
                .text_color(theme.success)
                .into_any_element(),
            Outcome::Failed => Icon::new(Lucide::TriangleAlert)
                .small()
                .text_color(theme.danger)
                .into_any_element(),
        };
        let header = h_flex()
            .px_4()
            .py_3()
            .gap_3()
            .child(icon)
            .child(
                v_flex()
                    .flex_1()
                    .min_w_0()
                    .gap_0p5()
                    .child(div().text_sm().font_medium().child(out.title.clone()))
                    .when_some(out.status.clone(), |d, s| d.child(ui::muted(s, cx))),
            )
            .map(|d| match (out.outcome, out.opens.clone()) {
                // A finished install from the prompt: Open (the app) or Done.
                (Outcome::Done, Some(package)) => d.child(
                    h_flex()
                        .gap_2()
                        .child(
                            Button::new("output-open")
                                .label("Open")
                                .small()
                                .primary()
                                .on_click(cx.listener(move |this, _, _, cx| {
                                    this.output = None;
                                    this.launch(&package, cx);
                                })),
                        )
                        .child(
                            Button::new("output-done")
                                .label("Done")
                                .small()
                                .outline()
                                .on_click(cx.listener(|this, _, _, cx| {
                                    this.output = None;
                                    cx.notify();
                                })),
                        ),
                ),
                _ => d.child(
                    Button::new("output-dismiss")
                        .icon(IconName::Close)
                        .small()
                        .ghost()
                        .disabled(out.outcome == Outcome::Running)
                        .accessibility_label("Dismiss")
                        .tooltip("Dismiss")
                        .on_click(cx.listener(|this, _, _, cx| {
                            this.output = None;
                            cx.notify();
                        })),
                ),
            });
        let log = (!out.log.is_empty()).then(|| {
            div()
                .id("output")
                .max_h(px(160.))
                .px_4()
                .py_2()
                .bg(theme.muted)
                .font_family(theme.mono_font_family.clone())
                .text_xs()
                .children(out.log.iter().map(|l| div().child(l.clone())))
                .overflow_y_scrollbar()
        });
        Some(Card::new().child(header).children(log))
    }
}

/// The storages (`prefix::preinstalled`) an app requesting `uses` needed that are still
/// installed though no installed app needs them now: the uninstall kept them for their data.
/// Each with its label and what it keeps.
fn released(prefix: &Prefix, uses: &[String]) -> Vec<(String, SharedString, SharedString)> {
    use prefix::preinstalled;
    let installed = packages::read(&prefix.packages_list()).unwrap_or_default();
    let permissions =
        settings::Permissions::load(&settings::permissions_path(&prefix.root)).unwrap_or_default();
    let needs = |p: &Package| {
        let uses = system::index::Index::read(&prefix.app_dir(&p.name)).uses;
        permissions.shared_store_uses(&p.name, uses)
    };
    installed
        .iter()
        .filter(|p| {
            preinstalled::is(&p.name, p.installer.as_deref())
                && preinstalled::needed_by(&p.name, uses)
                && !preinstalled::needed(&p.name, &installed, needs)
        })
        .map(|p| {
            let kept = preinstalled::kept(prefix, &p.name, &p.label);
            (p.name.clone(), p.label.clone().into(), kept.into())
        })
        .collect()
}

/// What a package is: an app when it has a desktop entry, else an add-on, named after the
/// app that installed it (`installer`, a package name) when that is listed.
fn kind(has_entry: bool, installer: Option<&str>, packages: &[Package]) -> Kind {
    if has_entry {
        return Kind::App;
    }
    let by = installer
        .map(str::trim)
        .filter(|i| !i.is_empty() && *i != microg::INSTALLER)
        .map(|i| {
            packages
                .iter()
                .find(|p| p.name == i)
                .map_or_else(|| i.to_owned(), |p| p.label.clone())
        });
    Kind::AddOn(by)
}

fn add_on_tag() -> Tag {
    Tag::secondary().small().child("Add-on")
}

/// The installed packages; none (logged) if the list is unreadable. Droiduin's preinstalled
/// system packages (Calendar and Contacts Storage) are part of Droiduin, not apps the user
/// manages: left out, as Android's app list hides its system apps.
fn read(list: &Path) -> Vec<Package> {
    let mut all = packages::read(list).unwrap_or_else(|e| {
        eprintln!("hub: {e}");
        Vec::new()
    });
    all.retain(|p| !prefix::preinstalled::is(&p.name, p.installer.as_deref()));
    all
}

/// What each of `packages`' native code runs as (`NativeCode::installed`).
fn native_code(prefix: &Prefix, packages: &[Package]) -> HashMap<String, NativeCode> {
    (packages.iter())
        .map(|p| {
            (
                p.name.clone(),
                NativeCode::installed(&prefix.app_dir(&p.name)),
            )
        })
        .collect()
}

/// The line under an app's name: package name, version, and for an add-on the app that
/// installed it.
fn details(p: &Package, kind: &Kind) -> String {
    format!("{}  ·  {}", p.name, version(p, kind))
}

/// `p`'s version, and the app that installed it for an add-on: [`details`] without the
/// package name, which an app's page shows with its copy button.
fn version(p: &Package, kind: &Kind) -> String {
    let base = format!("Version {}", p.version_name);
    match kind {
        Kind::AddOn(Some(by)) => format!("{base}  ·  Installed by {by}"),
        _ => base,
    }
}

/// `text` cut to at most `max` characters, with an ellipsis when cut.
fn short(text: &str, max: usize) -> String {
    match text.char_indices().nth(max) {
        Some((end, _)) => format!("{}…", text[..end].trim_end()),
        None => text.to_owned(),
    }
}

/// The crash card's description of `package`'s `crash`: why, then, when the run kept no log,
/// that it kept none and how to keep one; when the app ran out of Java heap, where to raise
/// its memory limit.
fn crash_note(crash: &Crash, package: &str) -> SharedString {
    if let Some(why) = crash.not_started() {
        return why.into();
    }
    let why = &crash.why;
    match crash.log {
        RunLog::NotKept => format!(
            "{why}. It was started without a log, as from a terminal, so its output went \
             there. To keep one next time, launch it from here or run \
             droiduin run --log {package}."
        )
        .into(),
        RunLog::NotStarted => format!("{why}. It ended before starting its log.").into(),
        RunLog::Kept if why.contains("OutOfMemoryError: Java heap space") => format!(
            "{why}. It ran out of memory: you can raise its memory limit under Advanced, below."
        )
        .into(),
        RunLog::Kept => why.clone(),
    }
}

/// Whether `p` matches the search box: its label or package name contains `query`,
/// ignoring case. An empty query matches everything.
fn matches(p: &Package, query: &str) -> bool {
    let query = query.to_lowercase();
    p.label.to_lowercase().contains(&query) || p.name.to_lowercase().contains(&query)
}

impl Render for AppsPage {
    fn render(&mut self, window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        if let Some(prompt) = &self.prompt {
            return install_prompt::page(prompt, cx);
        }
        let selected = self
            .selected
            .as_ref()
            .and_then(|name| self.packages.iter().find(|p| p.name == *name))
            .cloned();
        match selected {
            Some(p) => {
                self.window_size
                    .update(cx, |w, cx| w.show(&p.name, window, cx));
                let kind = self.kind(&p);
                self.app_page(&p, kind, cx)
            }
            // An uninstalled app's page closes.
            None => self.list(cx),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn package(name: &str, label: &str) -> Package {
        Package {
            name: name.into(),
            version_code: 42,
            version_name: "1.2.3".into(),
            label: label.into(),
            apk: String::new(),
            install_time_ms: 0,
            installer: None,
            uid: None,
        }
    }

    fn crash(why: &str, log: RunLog) -> Crash {
        Crash {
            why: why.into(),
            log,
        }
    }

    #[test]
    fn heap_crashes_point_to_the_memory_limit() {
        let oom = crash("java.lang.OutOfMemoryError: Java heap space", RunLog::Kept);
        assert!(crash_note(&oom, "a.b").ends_with("raise its memory limit under Advanced, below."));
        let other = "java.lang.OutOfMemoryError: Metaspace";
        assert_eq!(crash_note(&crash(other, RunLog::Kept), "a.b"), other);
    }

    #[test]
    fn crashes_without_a_log_say_how_to_keep_one() {
        let note = crash_note(&crash("Exit code 10", RunLog::NotKept), "com.example.x");
        assert!(note.starts_with("Exit code 10. It was started without a log"));
        assert!(note.ends_with("run droiduin run --log com.example.x."));
        assert_eq!(
            crash_note(&crash("no launcher activity", RunLog::NotStarted), "a.b"),
            "no launcher activity. It ended before starting its log."
        );
    }

    #[test]
    fn refused_starts_say_why_whatever_their_log() {
        let why = "Not started: its sandbox could not be set up on this system (x). Turn on \
                   Full access.";
        for log in [RunLog::Kept, RunLog::NotKept, RunLog::NotStarted] {
            assert_eq!(
                crash_note(&crash(why, log), "a.b"),
                "Its sandbox could not be set up on this system (x). Turn on Full access."
            );
        }
    }

    #[test]
    fn search_matches_label_or_package_ignoring_case() {
        let calc = package("com.darkempire78.opencalc", "OpenCalc");
        assert!(matches(&calc, ""));
        assert!(matches(&calc, "opencalc"));
        assert!(matches(&calc, "CALC"));
        assert!(matches(&calc, "DarkEmpire"));
        assert!(!matches(&calc, "notes"));
        // Case folding is Unicode-aware, not ASCII-only.
        assert!(matches(&package("org.example.o", "Öl"), "öl"));
    }

    #[test]
    fn details_show_package_version_and_installer() {
        let one = package("org.example.one", "One");
        assert_eq!(
            details(&one, &Kind::App),
            "org.example.one  ·  Version 1.2.3"
        );
        assert_eq!(
            details(&one, &Kind::AddOn(Some("Mihon".into()))),
            "org.example.one  ·  Version 1.2.3  ·  Installed by Mihon"
        );
        assert_eq!(details(&one, &Kind::AddOn(None)), details(&one, &Kind::App));
    }

    #[test]
    fn packages_without_a_desktop_entry_are_add_ons_of_their_installer() {
        let packages = [package("app.mihon", "Mihon")];
        assert_eq!(kind(true, Some("app.mihon"), &packages), Kind::App);
        assert_eq!(
            kind(false, Some("app.mihon\n"), &packages),
            Kind::AddOn(Some("Mihon".into()))
        );
        // An installer since uninstalled shows by its package name.
        assert_eq!(
            kind(false, Some("org.gone"), &packages),
            Kind::AddOn(Some("org.gone".into()))
        );
        assert_eq!(kind(false, None, &packages), Kind::AddOn(None));
        assert_eq!(kind(false, Some(""), &packages), Kind::AddOn(None));
    }

    #[test]
    fn components_manage_microgs_packages_only() {
        let mut gms = package("com.google.android.gms", "microG Settings");
        assert_eq!(component(&gms), None, "installed some other way");
        gms.installer = Some(microg::INSTALLER.into());
        assert_eq!(component(&gms), Some("microg"));
        let mut other = package("com.example.app", "App");
        other.installer = Some(microg::INSTALLER.into());
        assert_eq!(component(&other), None);
        // The Companion has no launcher: an add-on, installed by no app.
        assert_eq!(kind(false, Some(microg::INSTALLER), &[]), Kind::AddOn(None));
    }
}
