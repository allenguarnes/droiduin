//! settings: Droiduin's Android global settings: the per-prefix store, read-only sync with the
//! host desktop, and the Material You system palette.
//!
//! - [`Store`]: `$DROIDUIN_ROOT/data/system/settings.toml` ([`store_path`]), string keys per
//!   [`Namespace`] (`Settings.Global`/`Secure`/`System` plus `droiduin`), typed accessors, and
//!   atomic saves.
//! - [`Host`]: what the desktop says, from the freedesktop Settings portal over the session
//!   bus with KDE config files and the locale environment as fallbacks.
//! - [`Effective`]: the store with `follow_host` resolved against the host.
//! - [`Permissions`]: runtime permissions, `data/system/permissions.toml`
//!   ([`permissions_path`]): each app's answer per permission [`Group`], the default for new
//!   requests and the stand-in location, the shared folder mappings ([`Folder`], [`Mapping`],
//!   resolved against the XDG [`UserDirs`]), each app's sandbox switch and the files and
//!   folders it keeps from the file chooser ([`DocumentGrant`]), its own Theme, its own languages
//!   (Android 13's per-app language) and the ones it says it supports, its network access
//!   the IP block rules ([`firewall`]) and the DNS and proxy settings ([`dns`], [`proxy`]);
//!   written with [`update_permissions`].
//! - [`netlog`]: the per-app network activity log the brokers record and the hub shows.
//! - [`Identity`]: the device an app sees, Droiduin's own or one of the phone [`Profile`]s
//!   ([`profiles`]), chosen per app in [`Permissions`].
//! - `arm_translation`: whether native code built only for ARM runs through the translator
//!   (experimental, off by default).
//! - [`background`]: background caching, whether the broker keeps idle background app
//!   processes for a while ([`BackgroundCaching`]).
//! - [`heap`]: an app's memory limit (its Java heap's), the default and the choices this
//!   machine allows, chosen per app in [`Permissions`].
//! - [`WindowDefaults`], [`SizeMode`] and [`WindowPresets`]: the size app windows open at,
//!   how apps' windows may be sized (by default and each app's own), and the user's lists of
//!   sizes and ratios, kept in [`Permissions`] ([`crate::window`]).
//! - [`keymap`]: an app's keys bound to points of its window ([`KeyLayout`]), with its key
//!   mapping switches kept in [`Permissions`].
//! - [`watch`]: a background thread that reports each new [`Snapshot`] after the store or
//!   the host changes.
//! - [`Palette`]: the 65 `system_accent{1,2,3}_*` / `system_neutral{1,2}_*` colors from a
//!   seed, as Android 12+ generates them.
//! - [`DynamicColors`]: the 156 Material 3 role colors (`system_primary_light`,
//!   `system_on_surface_dark`, `system_primary_fixed`, ...) Android 15 derives from the same
//!   seed at a contrast level.
//!
//! The crate has no async runtime and no dependencies besides `rustix` and `dbus-lite`, a
//! small blocking D-Bus client of our own, and the watcher is one thread blocked in `poll`.
//!
//! # Integration contract for the runtime
//!
//! **Startup.** Resolve the prefix, then call [`watch`]`(&store_path(prefix), callback)`. It
//! returns the current [`Snapshot`]; keep the [`Watcher`] alive for the process lifetime.
//! A process that needs no live updates can call [`Snapshot::load`] instead.
//!
//! An app's process then calls [`Snapshot::resolve_for`] with its package, on this snapshot and
//! on each later one, so `effective` has the app's own Theme ([`AppPermissions::night_mode`]).
//!
//! **`Configuration`** from [`Effective`]:
//! - `uiMode = UI_MODE_TYPE_NORMAL | effective.ui_mode_night()`;
//! - `fontScale = effective.font_scale`;
//! - `setLocales(LocaleList.forLanguageTags(effective.locales.join(",")))`;
//! - `densityDpi` = the `DisplayMetrics.DENSITY_*` bucket nearest `160 × output scale ×
//!   density factor`, then the one nearest that times the render scale, with the app's own
//!   values ahead of the settings' ([`Snapshot::density_factor`], [`Snapshot::render_scale`];
//!   the `DROIDUIN_DENSITY_FACTOR` and `DROIDUIN_RENDER_SCALE` environment variables
//!   override both).
//!
//! **`android.provider.Settings`.** Serve `Settings.{Global,Secure,System}.getString(key)`
//! from [`Effective::lookup`]`(&snapshot.store, ns, key)`. It reports typed settings in
//! Android's format (`animator_duration_scale`, `transition_animation_scale`,
//! `window_animation_scale`, `font_scale`, `time_12_24`, `secure.ui_night_mode` 1/2,
//! `secure.contrast_level`, `system.system_locales`) and passes every other key through
//! from the store, so `follow_host` never reaches an app. `put*` from apps writes with
//! [`Store::set`] and [`Store::save`] (load, modify, save; there is no cross-process lock, the
//! last writer wins). `ValueAnimator`'s duration scale comes from
//! `effective.animator_duration_scale`.
//!
//! **Material You.** When [`Effective::palette`] is `Some`, override each framework-res color
//! [`Palette::named`] yields (`android:color/system_accent1_0` ... `system_neutral2_1000`,
//! opaque ARGB `int`s) and each one [`Effective::dynamic_colors`]`.named()` yields
//! (`system_<role>_light`, `system_<role>_dark`, fixed `system_<role>`; ARGB `int`s, opaque
//! except `system_control_highlight_*`) before resources are first read, as SystemUI's
//! theme overlay does. `None` keeps framework-res's own values (standard contrast).
//!
//! **Live changes.** The callback runs on the watcher thread (attach it to the JVM, or post
//! to the main looper) with the new snapshot whenever store, host or effective values differ
//! from the previous one. Compare with the previous snapshot:
//! - `night_mode`, `font_scale`, `locales` or `density_factor` changed: dispatch a
//!   configuration change (`CONFIG_UI_MODE`, `CONFIG_FONT_SCALE`, `CONFIG_LOCALE`,
//!   `CONFIG_DENSITY`) through the framework's normal configuration-change path;
//! - `accent` or `contrast` changed: recompute the palette and dynamic colors and apply them
//!   like an overlay change
//!   (`CONFIG_ASSETS_PATHS`: activities relaunch unless they handle it);
//! - any `Settings` value changed (compare [`Effective::lookup`] results, or the store's
//!   entries): notify `ContentObserver`s registered on `content://settings/<ns>/<key>`.
//!
//! The GUI hub uses the same API: [`Store`] typed setters plus [`Store::save`] to edit,
//! [`Snapshot::host`] to show what `follow_host` resolves to, and [`watch`] to stay current.

mod arm_translation;
pub mod background;
pub mod blocklist;
mod device;
pub mod dns;
mod documents;
mod effective;
pub mod firewall;
pub mod heap;
mod host;
pub mod keymap;
pub mod netlog;
mod palette;
mod permissions;
pub mod proxy;
mod storage;
mod store;
mod watch;
pub mod window;

pub use background::BackgroundCaching;
pub use device::{Identity, Profile, profiles};
pub use documents::DocumentGrant;
pub use effective::{Effective, UI_MODE_NIGHT_NO, UI_MODE_NIGHT_YES};
pub use host::Host;
pub use keymap::{Joystick, KeyLayout, KeyTap, MouseLook, PadStick};
pub use palette::{DynamicColors, NAMES as PALETTE_NAMES, Palette, SHADES as PALETTE_SHADES};
pub use permissions::{
    AccessLog, AppPermissions, BackgroundActivity, Grant, Group, NewRequests, Permissions, Place,
    access_log_path, custom_windows, forget_app, forget_window_sizes, parse_coordinates,
    parse_locale_tags, permissions_path, reset_app, retain_apps, update as update_permissions,
};
pub use storage::{Folder, Mapping, UserDirs};
pub use store::{
    FULL_LOGS_FOR, Namespace, NightMode, Pref, Renderer, Store, TimeFormat, full_logs_on,
    store_path,
};
pub use watch::{Snapshot, Watcher, watch};
pub use window::{
    BackKeys, PresetKind, SizeMode, TitleBar, WindowDefaults, WindowPreset, WindowPresets,
};
