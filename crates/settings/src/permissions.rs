//! Runtime permissions: `data/system/permissions.toml` under the prefix, next to the settings
//! store, in the same TOML subset ([`crate::Store`]):
//!
//! ```toml
//! [default]
//! version = "3"
//! new_requests = "allow_privately"
//! stand_in_place = "Paris"
//! stand_in_location = "48.8566,2.3522"
//! device = "pixel_9"
//! background = "restricted"
//! window_size = "720x960"
//! window_mode = "ratio:9:16"
//! window_remember = "false"
//! title_bar = "desktop"
//! back_swipe = "false"
//!
//! [window_sizes]
//! "450x800" = "show Phone"
//!
//! [window_ratios]
//! "9:16" = "show"
//!
//! [storage]
//! download = "/home/me/Downloads"
//! music = "none"
//!
//! [network]
//! block = "203.0.113.0/24, 2001:db8::/32 udp"
//! private_dns = "hostname"
//! private_dns_host = "dns.google"
//! dns_servers = "9.9.9.9, 2620:fe::fe"
//! block_domains = "ads.example.com, *.tracker.example"
//! block_lists = "https://example.com/hosts.txt"
//! http_proxy = "proxy.example:3128"
//! http_proxy_bypass = "*.example.org, 10.*"
//! socks_proxy = "127.0.0.1:1080"
//! activity_log = "true"
//!
//! [app."com.example.maps"]
//! declared = "location notifications"
//! location = "allow"
//! calendar = "private"
//! notifications = "deny"
//! full_access = "true"
//! install_packages = "true"
//! background = "restricted"
//! vpn = "true"
//! device = "droiduin"
//! locales = "de-DE,fr"
//! locale_config = "en,de-DE,fr"
//! night_mode = "light"
//! window = "ratio:16:9"
//! density_factor = "1.25"
//! render_scale = "2"
//! touch_input = "true"
//! key_mapping = "true"
//! key_hints = "true"
//! key_layout = "9:16 A@0.25,0.8 SPACE@0.5,0.9 STICK:W,A,S,D@0.2,0.75,0.12"
//! max_heap = "2048"
//! full_logs_until = "1800000000"
//! open_links = "false"
//! link_hosts = "example.com,*.example.org"
//! open_files = "false"
//! network = "false"
//! block = "192.0.2.7 tcp 443"
//! dns_filter = "false"
//! activity_log = "true"
//! ```
//!
//! Permissions are handled per [`Group`], AOSP's runtime permission groups
//! (PermissionController's `PermissionMapping`), with the media groups folded into
//! [`Group::Storage`]. A permission outside every group is a normal one: granted when the
//! manifest declares it. An app's group holds one [`Grant`] once answered; a missing one is
//! "not asked", and the first request then gets [`NewRequests`]' answer. For the groups with
//! a store of Droiduin's own ([`Group::has_private_store`]: the calendar, contacts and call
//! log), Allow is the store every allowed app shares and Allow privately a store of the
//! app's own.
//!
//! `version` is the file's format ([`VERSION`]); a file without it is version 1, where a
//! calendar's `private` meant the shared store, and in version 2 a contacts' or call log's
//! `private` still did: reading converts those to `allow` (its next write records the
//! version), so the app keeps what it had. `moving` lists the groups whose data `droiduin
//! calendar|contacts|call-log move` is moving between the app's stores: it reaches the shared
//! one meanwhile, whatever its answer (version 2 wrote `moving_calendars = "true"`).
//!
//! `[storage]` maps the shared folders ([`crate::storage`]). `[network]`'s `block` lists the
//! IP block rules for every app ([`crate::firewall`]); an app's own `block` adds its rules,
//! and `network = "false"` takes its network access (the effect of Android's INTERNET
//! permission, which an app declaring it otherwise holds) away. The other `[network]` keys
//! are the DNS settings ([`crate::dns`]) and the proxies ([`crate::proxy`]); an app's
//! `dns_filter = "false"` exempts it from the blocked domains. `activity_log = "true"` records
//! the network activity of every app (in `[network]`) or of one ([`crate::netlog`]). `full_access` turns an app's
//! sandbox off (no filesystem hiding, no D-Bus filter) from its next launch;
//! `install_packages` is Android's "install unknown apps" special access
//! (`REQUEST_INSTALL_PACKAGES`), which lets the app install other packages.
//! `background = "restricted"` is its "Background activity" switch turned off (Android's
//! "Allow background usage" off: the app op `RUN_ANY_IN_BACKGROUND` denied), which
//! `droiduin-system` reads: nothing starts the app in the background, and its alarms wait
//! until it is opened; and the app's processes read live, for its supervisor to end them all
//! once its last window is gone. `background = "allowed"` keeps it on. An app with neither
//! follows `[default]`'s `background = "restricted"` (none: allowed), which leaves out the
//! packages other apps depend on ([`prefix::background_exempt`]). `vpn` is the
//! user's consent to the app's VPN (`VpnService.prepare`'s dialog; Android's
//! `OP_ACTIVATE_VPN`), which the hub can take back. `device` is the
//! [`Identity`] the app sees (Droiduin's own or a phone profile), read at launch; the one in
//! `[default]` applies to apps without their own. `locales` are the app's own languages
//! (Android 13's per-app language, `LocaleManager.setApplicationLocales`), BCP-47 tags in
//! priority order ahead of the system's; `locale_config` is the list of languages the app
//! said it supports with `LocaleManager.setOverrideLocaleConfig` (possibly empty), in place
//! of its manifest's. `night_mode` is the app's own Theme, `light` or `dark` (none: the
//! `droiduin.night_mode` setting's), read live. `window` is the app's own [`SizeMode`] (none: `window_mode`'s);
//! `window_size`, `window_mode`, `window_remember`, `title_bar` and the `back_*` switches in
//! `[default]` are the [`WindowDefaults`], and `[window_sizes]` and `[window_ratios]` the
//! user's [`WindowPresets`] ([`crate::window`]). `density_factor` and `render_scale` are the
//! app's own Display size and Render resolution (none: the settings'). `touch_input` makes
//! the primary mouse button the app's finger (touchscreen taps and swipes), read at each
//! press. `key_mapping` makes the keys of `key_layout` ([`crate::keymap`]) touch their
//! points, and `key_hints` shows them over the running app; `key_edit` is the last time
//! (Unix ms) the Hub asked the running app to open its key mapping editor, which the app
//! acts on when it sees it change. `max_heap` is the app's memory limit in MB
//! ([`crate::heap`]; none: [`heap::DEFAULT_MB`]), read at launch. `full_logs_until` is when the
//! app's full logs turn themselves off (Unix seconds; [`crate::full_logs_on`]), read at
//! launch. `open_links` and `link_hosts` are the app's "Open by default" choices (Android's
//! `DomainVerificationUserState`): `open_links = "false"` stops it from opening web links at
//! all (`isLinkHandlingAllowed`), and `link_hosts` are the declared web hosts the user lets it
//! open without verification (`DOMAIN_STATE_SELECTED`). `open_files` is its "Open supported
//! files" switch: whether its desktop entry lists the file types it opens; unset, `droiduin`
//! decides from the desktop's other handlers when it writes the entry. Quoted keys
//! starting with `/` in an app's table are the files and folders it keeps from the file
//! chooser ([`crate::documents`]).
//!
//! The hub and apps both write the file, through [`update`], which holds an exclusive `flock`
//! on `permissions.toml.lock` for the read-modify-write. Running apps see changes through
//! [`crate::watch`], which watches this file too.
//!
//! [`AccessLog`] (`permission_access.toml`, same layout) records each app's last real access
//! to a group, for the hub's "recent access". Apps write it at most once a minute per group,
//! and nothing watches it.

use prefix::Prefix;
use std::{
    collections::{BTreeMap, BTreeSet},
    fmt::Write as _,
    fs::{self, File},
    io,
    path::{Path, PathBuf},
};

use crate::device::Identity;
use crate::dns::DnsSettings;
use crate::documents::DocumentGrant;
use crate::firewall::{BlockRule, format_rules, parse_rules};
use crate::heap;
use crate::keymap::KeyLayout;
use crate::proxy::ProxySettings;
use crate::storage::{Folder, Mapping};
use crate::store::{
    NightMode, is_bare_key, is_blank_or_comment, parse_entry, parse_string, push_quoted,
    write_atomic,
};
use crate::window::{
    DEFAULT_SIZE, PresetKind, SizeMode, TitleBar, WindowDefaults, WindowPresets, parse_window_size,
};

/// A runtime permission group.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum Group {
    Location,
    Contacts,
    Calendar,
    CallLog,
    Phone,
    Sms,
    Camera,
    Microphone,
    NearbyDevices,
    BodySensors,
    PhysicalActivity,
    Notifications,
    Storage,
}

/// AOSP `PermissionMapping`: platform permission to group.
const PERMISSIONS: &[(&str, Group)] = &[
    ("android.permission.ACCESS_FINE_LOCATION", Group::Location),
    ("android.permission.ACCESS_COARSE_LOCATION", Group::Location),
    (
        "android.permission.ACCESS_BACKGROUND_LOCATION",
        Group::Location,
    ),
    ("android.permission.READ_CONTACTS", Group::Contacts),
    ("android.permission.WRITE_CONTACTS", Group::Contacts),
    ("android.permission.GET_ACCOUNTS", Group::Contacts),
    ("android.permission.READ_CALENDAR", Group::Calendar),
    ("android.permission.WRITE_CALENDAR", Group::Calendar),
    ("android.permission.READ_CALL_LOG", Group::CallLog),
    ("android.permission.WRITE_CALL_LOG", Group::CallLog),
    ("android.permission.PROCESS_OUTGOING_CALLS", Group::CallLog),
    ("android.permission.READ_PHONE_STATE", Group::Phone),
    ("android.permission.READ_PHONE_NUMBERS", Group::Phone),
    ("android.permission.CALL_PHONE", Group::Phone),
    (
        "com.android.voicemail.permission.ADD_VOICEMAIL",
        Group::Phone,
    ),
    ("android.permission.USE_SIP", Group::Phone),
    ("android.permission.ANSWER_PHONE_CALLS", Group::Phone),
    ("android.permission.ACCEPT_HANDOVER", Group::Phone),
    ("android.permission.SEND_SMS", Group::Sms),
    ("android.permission.RECEIVE_SMS", Group::Sms),
    ("android.permission.READ_SMS", Group::Sms),
    ("android.permission.RECEIVE_WAP_PUSH", Group::Sms),
    ("android.permission.RECEIVE_MMS", Group::Sms),
    ("android.permission.READ_CELL_BROADCASTS", Group::Sms),
    ("android.permission.CAMERA", Group::Camera),
    ("android.permission.RECORD_AUDIO", Group::Microphone),
    (
        "android.permission.BLUETOOTH_ADVERTISE",
        Group::NearbyDevices,
    ),
    ("android.permission.BLUETOOTH_CONNECT", Group::NearbyDevices),
    ("android.permission.BLUETOOTH_SCAN", Group::NearbyDevices),
    ("android.permission.UWB_RANGING", Group::NearbyDevices),
    (
        "android.permission.NEARBY_WIFI_DEVICES",
        Group::NearbyDevices,
    ),
    ("android.permission.BODY_SENSORS", Group::BodySensors),
    (
        "android.permission.BODY_SENSORS_BACKGROUND",
        Group::BodySensors,
    ),
    (
        "android.permission.ACTIVITY_RECOGNITION",
        Group::PhysicalActivity,
    ),
    (
        "android.permission.POST_NOTIFICATIONS",
        Group::Notifications,
    ),
    ("android.permission.READ_EXTERNAL_STORAGE", Group::Storage),
    ("android.permission.WRITE_EXTERNAL_STORAGE", Group::Storage),
    ("android.permission.READ_MEDIA_AUDIO", Group::Storage),
    ("android.permission.READ_MEDIA_IMAGES", Group::Storage),
    ("android.permission.READ_MEDIA_VIDEO", Group::Storage),
    (
        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
        Group::Storage,
    ),
    ("android.permission.ACCESS_MEDIA_LOCATION", Group::Storage),
];

impl Group {
    pub const ALL: [Group; 13] = [
        Group::Location,
        Group::Contacts,
        Group::Calendar,
        Group::CallLog,
        Group::Phone,
        Group::Sms,
        Group::Camera,
        Group::Microphone,
        Group::NearbyDevices,
        Group::BodySensors,
        Group::PhysicalActivity,
        Group::Notifications,
        Group::Storage,
    ];

    /// The group of a platform permission; `None` for normal and unknown permissions.
    pub fn of(permission: &str) -> Option<Group> {
        PERMISSIONS
            .iter()
            .find(|(p, _)| *p == permission)
            .map(|&(_, g)| g)
    }

    /// The groups an app requesting `permissions` declares, in [`Group`] order. Every app
    /// can post notifications, so [`Group::Notifications`] is always one.
    pub fn declared_by<'a>(permissions: impl IntoIterator<Item = &'a str>) -> Vec<Group> {
        let mut groups: Vec<Group> = permissions.into_iter().filter_map(Group::of).collect();
        groups.push(Group::Notifications);
        groups.sort();
        groups.dedup();
        groups
    }

    /// The name in the file and across JNI.
    pub fn key(self) -> &'static str {
        match self {
            Group::Location => "location",
            Group::Contacts => "contacts",
            Group::Calendar => "calendar",
            Group::CallLog => "call_log",
            Group::Phone => "phone",
            Group::Sms => "sms",
            Group::Camera => "camera",
            Group::Microphone => "microphone",
            Group::NearbyDevices => "nearby_devices",
            Group::BodySensors => "body_sensors",
            Group::PhysicalActivity => "physical_activity",
            Group::Notifications => "notifications",
            Group::Storage => "storage",
        }
    }

    pub fn from_key(key: &str) -> Option<Group> {
        Group::ALL.into_iter().find(|g| g.key() == key)
    }

    /// The user-facing name, as Android's settings show it.
    pub fn label(self) -> &'static str {
        match self {
            Group::Location => "Location",
            Group::Contacts => "Contacts",
            Group::Calendar => "Calendar",
            Group::CallLog => "Call logs",
            Group::Phone => "Phone",
            Group::Sms => "SMS",
            Group::Camera => "Camera",
            Group::Microphone => "Microphone",
            Group::NearbyDevices => "Nearby devices",
            Group::BodySensors => "Body sensors",
            Group::PhysicalActivity => "Physical activity",
            Group::Notifications => "Notifications",
            Group::Storage => "Photos, media and files",
        }
    }

    /// The answers the user can give, in the order a dialog or the hub shows them. Groups
    /// without a real desktop source or a store of Droiduin's own offer no [`Grant::Allow`].
    pub fn choices(self) -> &'static [Grant] {
        match self {
            Group::Location
            | Group::Storage
            | Group::Microphone
            | Group::Camera
            | Group::Calendar
            | Group::Contacts
            | Group::CallLog
            | Group::Notifications => &[Grant::Allow, Grant::Private, Grant::Deny],
            _ => &[Grant::Private, Grant::Deny],
        }
    }

    /// Whether the group's data is a store of Droiduin's own (a preinstalled provider's):
    /// [`Grant::Allow`] is the store every allowed app shares, [`Grant::Private`] one of the
    /// app's own that no other app reaches. Switching between them switches stores (the app
    /// restarts), never moves data.
    pub fn has_private_store(self) -> bool {
        matches!(self, Group::Calendar | Group::Contacts | Group::CallLog)
    }

    /// The group with a store of Droiduin's own whose store `permission` reads or writes
    /// ([`Group::has_private_store`]): its group's for the calendar, contacts and call log
    /// permissions, `None` for the group's others (`GET_ACCOUNTS`,
    /// `PROCESS_OUTGOING_CALLS`), which reach no store.
    pub fn store_of(permission: &str) -> Option<Group> {
        const STORE: [&str; 6] = [
            "android.permission.READ_CALENDAR",
            "android.permission.WRITE_CALENDAR",
            "android.permission.READ_CONTACTS",
            "android.permission.WRITE_CONTACTS",
            "android.permission.READ_CALL_LOG",
            "android.permission.WRITE_CALL_LOG",
        ];
        STORE
            .contains(&permission)
            .then(|| Group::of(permission))
            .flatten()
    }

    /// The answer `default` gives a new request: `None` when the user is asked.
    pub fn default_grant(self, default: NewRequests) -> Option<Grant> {
        match default {
            NewRequests::Ask => None,
            NewRequests::Deny => Some(Grant::DenyFixed),
            NewRequests::AllowPrivately if self == Group::Notifications => Some(Grant::Allow),
            NewRequests::AllowPrivately => Some(Grant::Private),
        }
    }

    /// The answer an app targeting `target_sdk` has for the group before anyone asked:
    /// `default`'s ([`Group::default_grant`]), else, when the user would be asked, an old
    /// app's, as Android grants apps targeting API 22 or lower at install, and notifications
    /// below API 33. `None` while the user is still to be asked.
    pub fn unasked_grant(self, default: NewRequests, target_sdk: u32) -> Option<Grant> {
        self.default_grant(default).or(match self {
            Group::Notifications if target_sdk < 33 => Some(Grant::Allow),
            _ if target_sdk <= 22 => Some(Grant::Private),
            _ => None,
        })
    }
}

/// An app's answer for one group.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Grant {
    /// Granted with real data.
    Allow,
    /// Granted, with stand-in data the user controls.
    Private,
    /// Denied; the app may ask again (and explain why first).
    Deny,
    /// Denied, and further requests are answered without asking: denied twice, or by the
    /// "Don't allow without asking" default (Android's "don't ask again").
    DenyFixed,
}

impl Grant {
    pub fn key(self) -> &'static str {
        match self {
            Grant::Allow => "allow",
            Grant::Private => "private",
            Grant::Deny => "deny",
            Grant::DenyFixed => "deny_fixed",
        }
    }

    pub fn from_key(key: &str) -> Option<Grant> {
        [Grant::Allow, Grant::Private, Grant::Deny, Grant::DenyFixed]
            .into_iter()
            .find(|g| g.key() == key)
    }

    pub fn is_granted(self) -> bool {
        matches!(self, Grant::Allow | Grant::Private)
    }

    /// The user-facing name of the answer.
    pub fn label(self) -> &'static str {
        match self {
            Grant::Allow => "Allow",
            Grant::Private => "Allow privately",
            Grant::Deny | Grant::DenyFixed => "Don't allow",
        }
    }
}

/// What a request the user hasn't answered yet gets.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum NewRequests {
    /// Granted with stand-in data, without asking.
    #[default]
    AllowPrivately,
    /// The app shows Android's permission dialog.
    Ask,
    /// Denied without asking.
    Deny,
}

impl NewRequests {
    pub const ALL: [NewRequests; 3] = [
        NewRequests::AllowPrivately,
        NewRequests::Ask,
        NewRequests::Deny,
    ];

    pub fn key(self) -> &'static str {
        match self {
            NewRequests::AllowPrivately => "allow_privately",
            NewRequests::Ask => "ask",
            NewRequests::Deny => "deny",
        }
    }

    fn from_key(key: &str) -> Option<NewRequests> {
        NewRequests::ALL.into_iter().find(|n| n.key() == key)
    }
}

/// An app's own "Background activity" choice.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BackgroundActivity {
    Allow,
    /// Nothing starts it in the background.
    Restrict,
}

impl BackgroundActivity {
    pub fn key(self) -> &'static str {
        match self {
            BackgroundActivity::Allow => "allowed",
            BackgroundActivity::Restrict => "restricted",
        }
    }

    fn from_key(key: &str) -> Option<BackgroundActivity> {
        [BackgroundActivity::Allow, BackgroundActivity::Restrict]
            .into_iter()
            .find(|b| b.key() == key)
    }
}

/// The stand-in place that privately allowed location reports.
#[derive(Debug, Clone, PartialEq)]
pub struct Place {
    pub name: String,
    pub latitude: f64,
    pub longitude: f64,
}

impl Default for Place {
    fn default() -> Place {
        Place {
            name: "Paris".into(),
            latitude: 48.8566,
            longitude: 2.3522,
        }
    }
}

/// One app's permissions.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct AppPermissions {
    /// The groups its manifest declares (recorded at install and launch), in [`Group`] order.
    pub declared: Vec<Group>,
    pub grants: BTreeMap<Group, Grant>,
    /// Runs without the sandbox.
    pub full_access: bool,
    /// May install other packages ("install unknown apps").
    pub install_packages: bool,
    /// Its own Background activity; `None` follows
    /// [`Permissions::default_background_restricted`].
    pub background: Option<BackgroundActivity>,
    /// May set up a VPN (the user consented in `VpnService.prepare`'s dialog).
    pub vpn: bool,
    /// Files and folders it keeps from the file chooser, by path.
    pub documents: Vec<DocumentGrant>,
    /// The device identity it sees; `None` follows [`Permissions::default_device`].
    pub device: Option<Identity>,
    /// Its own languages, BCP-47 tags in priority order; empty follows the system's.
    pub locales: Vec<String>,
    /// The languages it declared supported at run time (`setOverrideLocaleConfig`); `None`
    /// keeps its manifest's.
    pub locale_config: Option<Vec<String>>,
    /// Its own Theme; `None` follows `droiduin.night_mode`.
    pub night_mode: Option<NightMode>,
    /// How its window may be sized; `None` follows [`WindowDefaults::mode`].
    pub window: Option<SizeMode>,
    /// Its own Display size, a factor on the output's density; `None` follows
    /// `droiduin.density_factor`.
    pub density_factor: Option<f32>,
    /// Its own Render resolution ([`crate::window::RENDER_SCALES`]); `None` follows
    /// `droiduin.render_scale`.
    pub render_scale: Option<f32>,
    /// The primary mouse button is a finger on the touchscreen ("Touch input").
    pub touch_input: bool,
    /// Its bound keys touch their points ("Key mapping"), while it has a [`KeyLayout`].
    pub key_mapping: bool,
    /// The bound keys show over the running app ("Show keys while playing").
    pub key_hints: bool,
    /// Its keys bound to points of its window ([`crate::keymap`]).
    pub key_layout: Option<KeyLayout>,
    /// When the Hub last asked it to open its key mapping editor (Unix ms; 0: never). The
    /// running app opens the editor when this changes; a start ignores it.
    pub key_edit: u64,
    /// Its memory limit in MB, one of [`heap::CHOICES_MB`] but the default; `None` has
    /// [`heap::DEFAULT_MB`].
    pub max_heap: Option<u32>,
    /// When its full logs turn off (Unix seconds); `None`: off ([`crate::full_logs_on`]).
    pub full_logs_until: Option<u64>,
    /// "Open supported links" is off: no web link opens in it.
    pub links_off: bool,
    /// The web hosts the user chose it for ("Open by default"), lower case.
    pub link_hosts: Vec<String>,
    /// "Open supported files": its desktop entry lists the file types it opens. `None`: the
    /// user hasn't chosen (`droiduin` decides).
    pub open_files: Option<bool>,
    /// Its network access is off: no INTERNET permission, though its manifest declares it.
    pub network_off: bool,
    /// Its own IP block rules, besides [`Permissions::blocked`].
    pub blocked: Vec<BlockRule>,
    /// The blocked domains don't apply to it.
    pub dns_filter_off: bool,
    /// Its network activity is recorded ([`crate::netlog`]).
    pub activity_log: bool,
    /// The groups whose data is being moved between its stores (`droiduin calendar move`,
    /// `droiduin contacts move`...): it reaches their shared store meanwhile.
    pub moving: Vec<Group>,
}

/// The runtime permissions of one prefix.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Permissions {
    pub new_requests: NewRequests,
    pub stand_in: Place,
    /// The device identity of apps without their own choice.
    pub default_device: Identity,
    /// Apps without their own Background activity choice have it off, but for the exempt
    /// ones ([`prefix::background_exempt`]).
    pub default_background_restricted: bool,
    /// The size new windows open at, the size mode of apps without their own, and whether
    /// each app's last size is remembered.
    pub window_defaults: WindowDefaults,
    /// The user's window sizes and ratios.
    pub window_presets: WindowPresets,
    /// Shared folder mappings; a missing folder has the default one.
    pub folders: BTreeMap<Folder, Mapping>,
    /// The IP block rules of every app.
    pub blocked: Vec<BlockRule>,
    /// The DNS settings of every app.
    pub dns: DnsSettings,
    /// The HTTP and SOCKS proxies of every app.
    pub proxy: ProxySettings,
    /// The network activity of every app is recorded ([`crate::netlog`]).
    pub activity_log: bool,
    pub apps: BTreeMap<String, AppPermissions>,
}

/// The file format [`Permissions::format`] writes; see the module docs for older ones.
pub const VERSION: u32 = 3;

/// `<prefix>/data/system/permissions.toml`.
pub fn permissions_path(prefix: &Path) -> PathBuf {
    prefix.join("data/system/permissions.toml")
}

/// The permissions file next to the settings store at `store_path`.
pub(crate) fn beside(store_path: &Path) -> PathBuf {
    store_path.with_file_name("permissions.toml")
}

impl Permissions {
    /// Reads `path`; empty if it does not exist.
    pub fn load(path: &Path) -> io::Result<Permissions> {
        Ok(Permissions::parse(&read(path)?))
    }

    /// Writes `path` atomically. Writers that may race others go through [`update`].
    pub fn save(&self, path: &Path) -> io::Result<()> {
        write_atomic(path, &self.format())
    }

    /// The stored answer of `package` for `group`; `None` when not asked.
    pub fn grant(&self, package: &str, group: Group) -> Option<Grant> {
        self.apps.get(package)?.grants.get(&group).copied()
    }

    /// Of the permissions `uses` that `package` requests, those through which it reaches a
    /// store every allowed app shares (what makes it need the preinstalled package serving
    /// it): all but the store permissions ([`Group::store_of`]) of a group it isn't allowed.
    /// Allowed privately, it has a store of its own; not asked or denied, none.
    pub fn shared_store_uses(&self, package: &str, mut uses: Vec<String>) -> Vec<String> {
        uses.retain(|u| {
            Group::store_of(u).is_none_or(|g| self.grant(package, g) == Some(Grant::Allow))
        });
        uses
    }

    /// Whether `package`'s data of `group` is being moved between its stores (`moving`).
    pub fn moving(&self, package: &str, group: Group) -> bool {
        self.apps
            .get(package)
            .is_some_and(|a| a.moving.contains(&group))
    }

    /// Whether `package` runs without the sandbox.
    pub fn full_access(&self, package: &str) -> bool {
        self.apps.get(package).is_some_and(|a| a.full_access)
    }

    /// Whether `package` may install other packages.
    pub fn install_packages(&self, package: &str) -> bool {
        self.apps.get(package).is_some_and(|a| a.install_packages)
    }

    /// Whether the background activity of `package`, installed by `installer`, is
    /// restricted: its own choice, else the default, which exempts what other apps depend on
    /// ([`prefix::background_exempt`]).
    pub fn background_restricted(&self, package: &str, installer: Option<&str>) -> bool {
        match self.apps.get(package).and_then(|a| a.background) {
            Some(own) => own == BackgroundActivity::Restrict,
            None => {
                self.default_background_restricted && !prefix::background_exempt(package, installer)
            }
        }
    }

    /// Whether the primary mouse button is a finger for `package` ("Touch input").
    pub fn touch_input(&self, package: &str) -> bool {
        self.apps.get(package).is_some_and(|a| a.touch_input)
    }

    /// `package`'s key layout while its key mapping is on: its bound keys touch their points
    /// and its window keeps the layout's ratio.
    pub fn key_mapping(&self, package: &str) -> Option<&KeyLayout> {
        let app = self.apps.get(package).filter(|a| a.key_mapping)?;
        app.key_layout.as_ref().filter(|l| !l.is_empty())
    }

    /// Whether `package`'s bound keys show over it while it runs.
    pub fn key_hints(&self, package: &str) -> bool {
        self.apps.get(package).is_some_and(|a| a.key_hints)
    }

    /// When the Hub last asked `package` to open its key mapping editor (Unix ms; 0: never).
    pub fn key_edit(&self, package: &str) -> u64 {
        self.apps.get(package).map_or(0, |a| a.key_edit)
    }

    /// Whether the user consented to `package`'s VPN.
    pub fn vpn(&self, package: &str) -> bool {
        self.apps.get(package).is_some_and(|a| a.vpn)
    }

    /// Whether `package` keeps its network access (the INTERNET permission, when its
    /// manifest declares it).
    pub fn network_allowed(&self, package: &str) -> bool {
        !self.apps.get(package).is_some_and(|a| a.network_off)
    }

    /// The IP block rules for `package`: every app's, then its own.
    pub fn blocked_for(&self, package: &str) -> impl Iterator<Item = &BlockRule> {
        let own = self.apps.get(package).map_or(&[][..], |a| &a.blocked[..]);
        self.blocked.iter().chain(own)
    }

    /// Whether the blocked domains apply to `package`.
    pub fn dns_filtered(&self, package: &str) -> bool {
        !self.apps.get(package).is_some_and(|a| a.dns_filter_off)
    }

    /// Whether `package`'s network activity is recorded: every app's is, or its own.
    pub fn activity_logged(&self, package: &str) -> bool {
        self.activity_log || self.apps.get(package).is_some_and(|a| a.activity_log)
    }

    /// The device identity `package` sees: its own choice, else the default.
    pub fn device(&self, package: &str) -> Identity {
        self.apps
            .get(package)
            .and_then(|a| a.device)
            .unwrap_or(self.default_device)
    }

    /// `package`'s memory limit in MB, as chosen (see [`heap::limit`] for what this machine
    /// allows).
    pub fn max_heap(&self, package: &str) -> u32 {
        self.apps
            .get(package)
            .and_then(|a| a.max_heap)
            .unwrap_or(heap::DEFAULT_MB)
    }

    /// Sets `package`'s memory limit in MB (the default is not stored).
    pub fn set_max_heap(&mut self, package: &str, mb: u32) {
        self.apps.entry(package.to_owned()).or_default().max_heap =
            (mb != heap::DEFAULT_MB).then_some(mb);
    }

    /// When `package`'s own full logs turn off (Unix seconds); `None` when they are off.
    pub fn full_logs_until(&self, package: &str) -> Option<u64> {
        self.apps.get(package).and_then(|a| a.full_logs_until)
    }

    pub fn set_full_logs_until(&mut self, package: &str, until: Option<u64>) {
        self.apps
            .entry(package.to_owned())
            .or_default()
            .full_logs_until = until;
    }

    /// Whether `package` may open web links ("Open supported links"), and the hosts the user
    /// chose it for.
    pub fn link_handling(&self, package: &str) -> (bool, &[String]) {
        self.apps
            .get(package)
            .map_or((true, &[][..]), |a| (!a.links_off, &a.link_hosts[..]))
    }

    /// Turns `package`'s "Open supported links" on or off.
    pub fn set_open_links(&mut self, package: &str, on: bool) {
        self.apps.entry(package.to_owned()).or_default().links_off = !on;
    }

    /// `package`'s "Open supported files" choice, if the user made one.
    pub fn open_files(&self, package: &str) -> Option<bool> {
        self.apps.get(package).and_then(|a| a.open_files)
    }

    /// Sets `package`'s "Open supported files".
    pub fn set_open_files(&mut self, package: &str, on: bool) {
        self.apps.entry(package.to_owned()).or_default().open_files = Some(on);
    }

    /// Chooses `package` for web links of `host` (lower case), or no longer. A host is
    /// chosen for one app at a time, as Android's `setDomainVerificationUserSelection`
    /// revokes other apps' selections: choosing it takes it from the apps that had it, which
    /// are returned.
    pub fn choose_link_host(&mut self, package: &str, host: &str, chosen: bool) -> Vec<String> {
        let mut taken = Vec::new();
        if chosen {
            for (name, app) in &mut self.apps {
                if name != package && app.link_hosts.iter().any(|h| h == host) {
                    app.link_hosts.retain(|h| h != host);
                    taken.push(name.clone());
                }
            }
        }
        let hosts = &mut self.apps.entry(package.to_owned()).or_default().link_hosts;
        match chosen {
            true if !hosts.iter().any(|h| h == host) => hosts.push(host.to_owned()),
            true => {}
            false => hosts.retain(|h| h != host),
        }
        taken
    }

    /// How `package`'s window may be sized: its own mode, else the default mode (which is
    /// Automatic unless the user chose another).
    pub fn window(&self, package: &str) -> SizeMode {
        self.own_window(package)
            .unwrap_or(self.window_defaults.mode)
    }

    /// `package`'s own size mode; `None` when it uses the default.
    pub fn own_window(&self, package: &str) -> Option<SizeMode> {
        self.apps.get(package).and_then(|a| a.window)
    }

    /// Makes every app use the default size mode (the Windows page's reset; see
    /// [`forget_window_sizes`] for the sizes they remember).
    pub fn reset_windows(&mut self) {
        for app in self.apps.values_mut() {
            app.window = None;
        }
    }

    /// The languages `package` chose for itself; empty when it follows the system's.
    pub fn locales(&self, package: &str) -> &[String] {
        self.apps.get(package).map_or(&[], |a| &a.locales)
    }

    /// The supported languages `package` set at run time, if it did.
    pub fn locale_config(&self, package: &str) -> Option<&[String]> {
        self.apps.get(package)?.locale_config.as_deref()
    }

    /// The files and folders `package` keeps from the file chooser.
    pub fn documents(&self, package: &str) -> &[DocumentGrant] {
        self.apps.get(package).map_or(&[], |a| &a.documents)
    }

    /// Keeps `grant` for `package`, replacing one for the same path.
    pub fn persist_document(&mut self, package: &str, grant: DocumentGrant) {
        let docs = &mut self.apps.entry(package.to_owned()).or_default().documents;
        docs.retain(|d| d.path != grant.path);
        docs.push(grant);
        docs.sort_by(|a, b| a.path.cmp(&b.path));
    }

    /// Forgets `package`'s grant for `path`; whether it had one.
    pub fn release_document(&mut self, package: &str, path: &Path) -> bool {
        let Some(app) = self.apps.get_mut(package) else {
            return false;
        };
        let before = app.documents.len();
        app.documents.retain(|d| d.path != path);
        app.documents.len() != before
    }

    /// Where shared `folder` maps.
    pub fn folder(&self, folder: Folder) -> Mapping {
        self.folders.get(&folder).cloned().unwrap_or_default()
    }

    /// Sets the mapping of `folder` (the default is not stored).
    pub fn set_folder(&mut self, folder: Folder, mapping: Mapping) {
        match mapping {
            Mapping::Default => self.folders.remove(&folder),
            m => self.folders.insert(folder, m),
        };
    }

    /// Sets (or with `None`, forgets) the answer of `package` for `group`.
    pub fn set_grant(&mut self, package: &str, group: Group, grant: Option<Grant>) {
        let app = self.apps.entry(package.to_owned()).or_default();
        match grant {
            Some(g) => {
                app.grants.insert(group, g);
            }
            None => {
                app.grants.remove(&group);
            }
        }
    }

    fn parse(text: &str) -> Permissions {
        let mut out = Permissions::default();
        let mut version = 1;
        for (table, key, value) in entries(text) {
            match table {
                Table::Presets(kind) => {
                    let list = out.window_presets.list_mut(kind);
                    if key.is_empty() {
                        // The table's header: its entries replace the default list.
                        list.clear();
                    } else {
                        WindowPresets::read_entry(list, kind, &key, &value);
                    }
                }
                Table::Default => match key.as_str() {
                    "version" => version = value.parse().unwrap_or(1),
                    "new_requests" => {
                        if let Some(n) = NewRequests::from_key(&value) {
                            out.new_requests = n;
                        }
                    }
                    "stand_in_place" => out.stand_in.name = value,
                    "device" => {
                        if let Some(i) = Identity::from_key(&value) {
                            out.default_device = i;
                        }
                    }
                    "background" => out.default_background_restricted = value == "restricted",
                    "window_size" => {
                        if let Some(size) = parse_window_size(&value) {
                            out.window_defaults.size = size;
                        }
                    }
                    "window_mode" => {
                        if let Some(mode) = SizeMode::from_key(&value) {
                            out.window_defaults.mode = mode;
                        }
                    }
                    "window_remember" => out.window_defaults.remember = value != "false",
                    "title_bar" => {
                        if let Some(t) = TitleBar::from_key(&value) {
                            out.window_defaults.title_bar = t;
                        }
                    }
                    k if k.starts_with("back_") => {
                        for (name, on) in out.window_defaults.back.fields() {
                            if name == k {
                                *on = value != "false";
                            }
                        }
                    }
                    "stand_in_location" => {
                        if let Some((lat, lon)) = parse_coordinates(&value) {
                            (out.stand_in.latitude, out.stand_in.longitude) = (lat, lon);
                        }
                    }
                    _ => {}
                },
                Table::Storage => {
                    if let (Some(f), Some(m)) = (Folder::from_key(&key), Mapping::parse(&value)) {
                        out.set_folder(f, m);
                    }
                }
                Table::Network => {
                    if key == "block" {
                        out.blocked = parse_rules(&value);
                    } else if key == "activity_log" {
                        out.activity_log = value == "true";
                    } else if !out.dns.read_entry(&key, &value) {
                        out.proxy.read_entry(&key, &value);
                    }
                }
                Table::App(package) => {
                    let app = out.apps.entry(package).or_default();
                    if key == "declared" {
                        app.declared = Group::ALL
                            .into_iter()
                            .filter(|g| value.split_whitespace().any(|k| k == g.key()))
                            .collect();
                    } else if key == "full_access" {
                        app.full_access = value == "true";
                    } else if key == "install_packages" {
                        app.install_packages = value == "true";
                    } else if key == "background" {
                        app.background = BackgroundActivity::from_key(&value);
                    } else if key == "vpn" {
                        app.vpn = value == "true";
                    } else if key == "device" {
                        app.device = Identity::from_key(&value);
                    } else if key == "night_mode" {
                        app.night_mode = NightMode::from_key(&value);
                    } else if key == "window" {
                        app.window = SizeMode::from_key(&value);
                    } else if key == "density_factor" {
                        app.density_factor = crate::window::density_factor(&value);
                    } else if key == "render_scale" {
                        app.render_scale = crate::window::render_scale(&value);
                    } else if key == "touch_input" {
                        app.touch_input = value == "true";
                    } else if key == "key_mapping" {
                        app.key_mapping = value == "true";
                    } else if key == "key_hints" {
                        app.key_hints = value == "true";
                    } else if key == "key_layout" {
                        app.key_layout = KeyLayout::parse(&value);
                    } else if key == "key_edit" {
                        app.key_edit = value.parse().unwrap_or(0);
                    } else if key == "max_heap" {
                        app.max_heap = value
                            .parse()
                            .ok()
                            .filter(|mb| *mb != heap::DEFAULT_MB && heap::CHOICES_MB.contains(mb));
                    } else if key == "full_logs_until" {
                        app.full_logs_until = value.parse().ok();
                    } else if key == "open_links" {
                        app.links_off = value == "false";
                    } else if key == "open_files" {
                        app.open_files = Some(value == "true");
                    } else if key == "network" {
                        app.network_off = value == "false";
                    } else if key == "block" {
                        app.blocked = parse_rules(&value);
                    } else if key == "dns_filter" {
                        app.dns_filter_off = value == "false";
                    } else if key == "activity_log" {
                        app.activity_log = value == "true";
                    } else if key == "moving" {
                        app.moving = value
                            .split_whitespace()
                            .filter_map(Group::from_key)
                            .collect();
                    } else if key == "moving_calendars" {
                        // Version 2.
                        if value == "true" && !app.moving.contains(&Group::Calendar) {
                            app.moving.push(Group::Calendar);
                        }
                    } else if key == "link_hosts" {
                        app.link_hosts = value
                            .split(',')
                            .filter(|h| !h.is_empty())
                            .map(str::to_ascii_lowercase)
                            .collect();
                    } else if key == "locales" {
                        app.locales = parse_locale_tags(&value).unwrap_or_default();
                    } else if key == "locale_config" {
                        app.locale_config = parse_locale_tags(&value);
                    } else if DocumentGrant::is_key(&key) {
                        if let Some(d) = DocumentGrant::parse(&key, &value) {
                            app.documents.retain(|o| o.path != d.path);
                            app.documents.push(d);
                            app.documents.sort_by(|a, b| a.path.cmp(&b.path));
                        }
                    } else if let (Some(g), Some(grant)) =
                        (Group::from_key(&key), Grant::from_key(&value))
                    {
                        app.grants.insert(g, grant);
                    }
                }
            }
        }
        // A "private" that meant the store allowed apps share: the calendar's before version
        // 2, the contacts' and call log's before version 3.
        let shared_private: &[Group] = match version {
            ..2 => &[Group::Calendar, Group::Contacts, Group::CallLog],
            2 => &[Group::Contacts, Group::CallLog],
            _ => &[],
        };
        for app in out.apps.values_mut() {
            for group in shared_private {
                if let Some(g @ Grant::Private) = app.grants.get_mut(group) {
                    *g = Grant::Allow;
                }
            }
        }
        out
    }

    /// The file's text.
    pub fn format(&self) -> String {
        let mut out = String::from("# Droiduin runtime permissions. The hub edits this file.\n");
        let _ = write!(
            out,
            "\n[default]\nversion = \"{VERSION}\"\nnew_requests = \"{}\"\nstand_in_location = \"{},{}\"\nstand_in_place = ",
            self.new_requests.key(),
            self.stand_in.latitude,
            self.stand_in.longitude
        );
        push_quoted(&mut out, &self.stand_in.name);
        out.push('\n');
        if self.default_device != Identity::Droiduin {
            let _ = writeln!(out, "device = \"{}\"", self.default_device.key());
        }
        if self.default_background_restricted {
            out.push_str("background = \"restricted\"\n");
        }
        let window = self.window_defaults;
        if window.size != DEFAULT_SIZE {
            let (w, h) = window.size;
            let _ = writeln!(out, "window_size = \"{w}x{h}\"");
        }
        if window.mode != SizeMode::Auto {
            let _ = writeln!(out, "window_mode = \"{}\"", window.mode.key());
        }
        if !window.remember {
            out.push_str("window_remember = \"false\"\n");
        }
        if window.title_bar != TitleBar::default() {
            let _ = writeln!(out, "title_bar = \"{}\"", window.title_bar.key());
        }
        let mut back = window.back;
        for (name, on) in back.fields() {
            if !*on {
                let _ = writeln!(out, "{name} = \"false\"");
            }
        }
        for (kind, table) in [
            (PresetKind::Size, "window_sizes"),
            (PresetKind::Ratio, "window_ratios"),
        ] {
            let list = self.window_presets.list(kind);
            if *list != WindowPresets::defaults(kind) {
                let _ = writeln!(out, "\n[{table}]");
                for preset in list {
                    let (key, value) = WindowPresets::entry(kind, preset);
                    push_quoted(&mut out, &key);
                    out.push_str(" = ");
                    push_quoted(&mut out, &value);
                    out.push('\n');
                }
            }
        }
        if !self.folders.is_empty() {
            out.push_str("\n[storage]\n");
            for (folder, mapping) in &self.folders {
                if let Some(v) = mapping.key() {
                    let _ = write!(out, "{} = ", folder.key());
                    push_quoted(&mut out, &v);
                    out.push('\n');
                }
            }
        }
        if !self.blocked.is_empty()
            || !self.dns.is_default()
            || !self.proxy.is_default()
            || self.activity_log
        {
            out.push_str("\n[network]\n");
            if !self.blocked.is_empty() {
                out.push_str("block = ");
                push_quoted(&mut out, &format_rules(&self.blocked));
                out.push('\n');
            }
            for (key, value) in self.dns.entries().into_iter().chain(self.proxy.entries()) {
                let _ = write!(out, "{key} = ");
                push_quoted(&mut out, &value);
                out.push('\n');
            }
            if self.activity_log {
                out.push_str("activity_log = \"true\"\n");
            }
        }
        for (package, app) in &self.apps {
            if app.declared.is_empty()
                && app.grants.is_empty()
                && !app.full_access
                && !app.install_packages
                && app.background.is_none()
                && !app.vpn
                && app.documents.is_empty()
                && app.device.is_none()
                && app.locales.is_empty()
                && app.locale_config.is_none()
                && app.night_mode.is_none()
                && app.window.is_none()
                && app.density_factor.is_none()
                && app.render_scale.is_none()
                && !app.touch_input
                && !app.key_mapping
                && !app.key_hints
                && app.key_layout.is_none()
                && app.key_edit == 0
                && app.max_heap.is_none()
                && app.full_logs_until.is_none()
                && !app.links_off
                && app.link_hosts.is_empty()
                && app.open_files.is_none()
                && !app.network_off
                && app.blocked.is_empty()
                && !app.dns_filter_off
                && !app.activity_log
                && app.moving.is_empty()
            {
                continue;
            }
            app_header(&mut out, package);
            if !app.declared.is_empty() {
                let keys: Vec<_> = app.declared.iter().map(|g| g.key()).collect();
                let _ = writeln!(out, "declared = \"{}\"", keys.join(" "));
            }
            for (group, grant) in &app.grants {
                let _ = writeln!(out, "{} = \"{}\"", group.key(), grant.key());
            }
            if app.full_access {
                out.push_str("full_access = \"true\"\n");
            }
            if app.install_packages {
                out.push_str("install_packages = \"true\"\n");
            }
            if let Some(b) = app.background {
                let _ = writeln!(out, "background = \"{}\"", b.key());
            }
            if app.vpn {
                out.push_str("vpn = \"true\"\n");
            }
            if let Some(d) = app.device {
                let _ = writeln!(out, "device = \"{}\"", d.key());
            }
            if !app.locales.is_empty() {
                let _ = writeln!(out, "locales = \"{}\"", app.locales.join(","));
            }
            if let Some(tags) = &app.locale_config {
                let _ = writeln!(out, "locale_config = \"{}\"", tags.join(","));
            }
            if let Some(mode) = app.night_mode {
                let _ = writeln!(out, "night_mode = \"{}\"", mode.key());
            }
            if let Some(mode) = app.window {
                let _ = writeln!(out, "window = \"{}\"", mode.key());
            }
            if let Some(f) = app.density_factor {
                let _ = writeln!(out, "density_factor = \"{f}\"");
            }
            if let Some(r) = app.render_scale {
                let _ = writeln!(out, "render_scale = \"{r}\"");
            }
            if app.touch_input {
                out.push_str("touch_input = \"true\"\n");
            }
            if app.key_mapping {
                out.push_str("key_mapping = \"true\"\n");
            }
            if app.key_hints {
                out.push_str("key_hints = \"true\"\n");
            }
            if let Some(layout) = &app.key_layout {
                let _ = writeln!(out, "key_layout = \"{}\"", layout.format());
            }
            if app.key_edit != 0 {
                let _ = writeln!(out, "key_edit = \"{}\"", app.key_edit);
            }
            if let Some(mb) = app.max_heap {
                let _ = writeln!(out, "max_heap = \"{mb}\"");
            }
            if let Some(until) = app.full_logs_until {
                let _ = writeln!(out, "full_logs_until = \"{until}\"");
            }
            if app.links_off {
                out.push_str("open_links = \"false\"\n");
            }
            if !app.link_hosts.is_empty() {
                let _ = writeln!(out, "link_hosts = \"{}\"", app.link_hosts.join(","));
            }
            if let Some(on) = app.open_files {
                let _ = writeln!(out, "open_files = \"{on}\"");
            }
            if app.network_off {
                out.push_str("network = \"false\"\n");
            }
            if !app.blocked.is_empty() {
                out.push_str("block = ");
                push_quoted(&mut out, &format_rules(&app.blocked));
                out.push('\n');
            }
            if app.dns_filter_off {
                out.push_str("dns_filter = \"false\"\n");
            }
            if app.activity_log {
                out.push_str("activity_log = \"true\"\n");
            }
            if !app.moving.is_empty() {
                let keys: Vec<&str> = app.moving.iter().map(|g| g.key()).collect();
                let _ = writeln!(out, "moving = \"{}\"", keys.join(" "));
            }
            for d in &app.documents {
                push_quoted(&mut out, &d.path.to_string_lossy());
                out.push_str(" = ");
                push_quoted(&mut out, &d.value());
                out.push('\n');
            }
        }
        out
    }
}

/// Comma-separated BCP-47 tags (`LocaleList.toLanguageTags`), as the file and the sandbox
/// host's requests carry them; `""` is the empty list. `None` when a tag is malformed: only
/// ASCII letters, digits and inner `-` are allowed. Duplicates after the first are dropped.
pub fn parse_locale_tags(text: &str) -> Option<Vec<String>> {
    let mut tags: Vec<String> = Vec::new();
    if text.is_empty() {
        return Some(tags);
    }
    for tag in text.split(',') {
        let ok = !tag.is_empty()
            && tag.len() <= 64
            && tag
                .split('-')
                .all(|part| !part.is_empty() && part.bytes().all(|b| b.is_ascii_alphanumeric()));
        if !ok {
            return None;
        }
        if !tags.iter().any(|t| t.eq_ignore_ascii_case(tag)) {
            tags.push(tag.to_owned());
        }
    }
    Some(tags)
}

/// `lat,lon` in degrees, in range.
pub fn parse_coordinates(v: &str) -> Option<(f64, f64)> {
    let (lat, lon) = v.split_once(',')?;
    let lat = lat.trim().parse::<f64>().ok()?;
    let lon = lon.trim().parse::<f64>().ok()?;
    ((-90.0..=90.0).contains(&lat) && (-180.0..=180.0).contains(&lon)).then_some((lat, lon))
}

/// Reads `path`, lets `change` edit it, and saves it, all under an exclusive lock on
/// `<path>.lock` (held until the new file is in place), so the hub and running apps never
/// lose each other's answers. Returns the saved permissions.
pub fn update(path: &Path, change: impl FnOnce(&mut Permissions)) -> io::Result<Permissions> {
    let _lock = lock(path)?;
    let mut p = Permissions::load(path)?;
    let before = p.clone();
    change(&mut p);
    if p != before {
        p.save(path)?;
    }
    Ok(p)
}

/// Each app's last real access to a group, in ms since the epoch.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct AccessLog {
    pub apps: BTreeMap<String, BTreeMap<Group, u64>>,
}

/// `<prefix>/data/system/permission_access.toml`.
pub fn access_log_path(prefix: &Path) -> PathBuf {
    prefix.join("data/system/permission_access.toml")
}

impl AccessLog {
    pub fn load(path: &Path) -> io::Result<AccessLog> {
        let mut out = AccessLog::default();
        for (table, key, value) in entries(&read(path)?) {
            if let (Table::App(package), Some(g), Ok(ms)) =
                (table, Group::from_key(&key), value.parse())
            {
                out.apps.entry(package).or_default().insert(g, ms);
            }
        }
        Ok(out)
    }

    /// Records that `package` used `group` at `ms` (locked read-modify-write).
    pub fn record(path: &Path, package: &str, group: Group, ms: u64) -> io::Result<()> {
        let _lock = lock(path)?;
        let mut log = AccessLog::load(path)?;
        log.apps
            .entry(package.to_owned())
            .or_default()
            .insert(group, ms);
        log.save(path)
    }

    fn save(&self, path: &Path) -> io::Result<()> {
        let mut out = String::from("# Droiduin: each app's last access to real data.\n");
        for (package, groups) in &self.apps {
            app_header(&mut out, package);
            for (g, ms) in groups {
                let _ = writeln!(out, "{} = \"{ms}\"", g.key());
            }
        }
        write_atomic(path, &out)
    }
}

/// Removes `package` from the permissions at `permissions` and from the access log next to
/// them (uninstall, and a first install: as on Android, an app installed again starts with
/// nothing remembered).
pub fn forget_app(permissions: &Path, package: &str) -> io::Result<()> {
    retain_apps(permissions, |p| p != package)
}

/// Keeps only the apps `keep` accepts in the permissions at `permissions` and in the access
/// log next to them. `keep` runs under the permissions' lock, which an install takes to add
/// its app only after listing the package, so checking the installed packages there never
/// drops an app being installed.
pub fn retain_apps(permissions: &Path, mut keep: impl FnMut(&str) -> bool) -> io::Result<()> {
    update(permissions, |p| p.apps.retain(|package, _| keep(package)))?;
    retain_access(permissions, keep)
}

/// Forgets what `package` was allowed and given (clear data, as Android resets an app's
/// runtime permissions and URI grants): its answers, kept files and folders, the languages
/// it declared at run time, and its access log. The user's choices for it in the hub
/// (theme, window, languages, device, sandbox, installing apps, memory limit) stay.
pub fn reset_app(permissions: &Path, package: &str) -> io::Result<()> {
    update(permissions, |p| {
        if let Some(app) = p.apps.get_mut(package) {
            app.grants.clear();
            app.documents.clear();
            app.locale_config = None;
        }
    })?;
    retain_access(permissions, |p| p != package)
}

/// The apps with window settings of their own: a size mode in `permissions`, or a size
/// remembered in their data dir.
pub fn custom_windows(prefix: &Prefix, permissions: &Permissions) -> BTreeSet<String> {
    let mut apps: BTreeSet<String> = permissions
        .apps
        .iter()
        .filter(|(_, a)| a.window.is_some())
        .map(|(package, _)| package.clone())
        .collect();
    apps.extend(remembered_sizes(prefix).map(|(package, _)| package));
    apps
}

/// Deletes every app's remembered window size, so each opens at the default size again.
/// Apps running now remember theirs again when their window closes.
pub fn forget_window_sizes(prefix: &Prefix) -> io::Result<()> {
    for (_, file) in remembered_sizes(prefix) {
        match fs::remove_file(&file) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
            _ => {}
        }
    }
    Ok(())
}

/// The apps in `data/data` with a remembered window size, and its file.
fn remembered_sizes(prefix: &Prefix) -> impl Iterator<Item = (String, PathBuf)> {
    let dirs = fs::read_dir(prefix.root.join("data/data"))
        .into_iter()
        .flatten();
    dirs.filter_map(move |entry| {
        let package = entry.ok()?.file_name().into_string().ok()?;
        let file = prefix.window_size(&package);
        (!package.starts_with('.') && file.is_file()).then_some((package, file))
    })
}

/// Keeps only the apps `keep` accepts in the access log next to `permissions`.
fn retain_access(permissions: &Path, mut keep: impl FnMut(&str) -> bool) -> io::Result<()> {
    let path = permissions.with_file_name("permission_access.toml");
    let _lock = lock(&path)?;
    let mut log = AccessLog::load(&path)?;
    let before = log.apps.len();
    log.apps.retain(|package, _| keep(package));
    if log.apps.len() != before {
        log.save(&path)?;
    }
    Ok(())
}

fn lock(path: &Path) -> io::Result<File> {
    if let Some(dir) = path.parent() {
        fs::create_dir_all(dir)?;
    }
    let mut name = path.as_os_str().to_owned();
    name.push(".lock");
    let lock = File::create(PathBuf::from(name))?;
    // flock(LOCK_EX): released when the file closes, or when the process dies.
    lock.lock()?;
    Ok(lock)
}

fn read(path: &Path) -> io::Result<String> {
    match fs::read_to_string(path) {
        Ok(text) => Ok(text),
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(String::new()),
        Err(e) => Err(io::Error::new(e.kind(), format!("{}: {e}", path.display()))),
    }
}

#[derive(Clone)]
enum Table {
    Default,
    Storage,
    Network,
    Presets(PresetKind),
    App(String),
}

/// `[default]`, `[storage]`, `[network]`, the preset lists' and `[app."<package>"]` entries; other tables
/// and bad lines are skipped. A preset list's header comes as an entry with an empty key
/// (no real key is empty), so an empty list is told from a missing one.
fn entries(text: &str) -> Vec<(Table, String, String)> {
    let mut out = Vec::new();
    let mut table: Option<Table> = None;
    for line in text.lines() {
        let line = line.trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        if let Some(rest) = line.strip_prefix('[') {
            table = None;
            if let Some(name) = rest.strip_suffix(']').or_else(|| {
                rest.split_once(']')
                    .filter(|(_, t)| is_blank_or_comment(t))
                    .map(|(n, _)| n)
            }) {
                table = match name.trim() {
                    "default" => Some(Table::Default),
                    "storage" => Some(Table::Storage),
                    "network" => Some(Table::Network),
                    "window_sizes" => Some(Table::Presets(PresetKind::Size)),
                    "window_ratios" => Some(Table::Presets(PresetKind::Ratio)),
                    name => name.strip_prefix("app.").and_then(|pkg| {
                        if pkg.starts_with('"') {
                            parse_string(pkg)
                                .filter(|(_, tail)| tail.trim().is_empty())
                                .map(|(p, _)| p)
                        } else {
                            is_bare_key(pkg).then(|| pkg.to_owned())
                        }
                        .map(Table::App)
                    }),
                };
                if let Some(t @ Table::Presets(_)) = &table {
                    out.push((t.clone(), String::new(), String::new()));
                }
            }
            continue;
        }
        let Some((key, value)) = parse_entry(line) else {
            continue;
        };
        if let Some(t) = &table {
            out.push((t.clone(), key, value));
        }
    }
    out
}

fn app_header(out: &mut String, package: &str) {
    out.push_str("\n[app.");
    push_quoted(out, package);
    out.push_str("]\n");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn proxy_settings_round_trip() {
        let mut p = Permissions::default();
        p.proxy.http = crate::proxy::Server::http("proxy.test", "3128").ok();
        p.proxy.http_bypass = vec!["*.local".into()];
        p.proxy.socks = crate::proxy::Server::socks("127.0.0.1", "1080").ok();
        let text = p.format();
        assert!(
            text.contains("\n[network]\nhttp_proxy = \"proxy.test:3128\"\n"),
            "{text}"
        );
        assert_eq!(Permissions::parse(&text), p);
    }

    #[test]
    fn dns_settings_round_trip() {
        let mut p = Permissions::default();
        p.dns.private_dns = crate::dns::PrivateDnsMode::Hostname;
        p.dns.private_dns_host = "dns.google".into();
        p.dns.servers = crate::dns::parse_servers("9.9.9.9, [::1]:5353");
        p.dns.blocked = crate::dns::parse_domains("ads.example.com, *.tracker.test");
        p.dns.lists = vec!["https://example.com/a.txt".into()];
        p.apps.entry("org.x".into()).or_default().dns_filter_off = true;
        let text = p.format();
        assert!(
            text.contains("\n[network]\nprivate_dns = \"hostname\"\n"),
            "{text}"
        );
        assert!(text.contains("dns_filter = \"false\"\n"), "{text}");
        let back = Permissions::parse(&text);
        assert_eq!(back, p);
        assert!(!back.dns_filtered("org.x"));
        assert!(back.dns_filtered("org.y"));
    }

    #[test]
    fn activity_log_round_trips() {
        let mut p = Permissions::default();
        assert!(!p.activity_logged("org.x"));
        p.apps.entry("org.x".into()).or_default().activity_log = true;
        let text = p.format();
        assert!(!text.contains("[network]"), "{text}");
        assert!(text.contains("activity_log = \"true\"\n"), "{text}");
        assert_eq!(Permissions::parse(&text), p);
        assert!(p.activity_logged("org.x") && !p.activity_logged("org.y"));
        p.activity_log = true;
        let text = p.format();
        assert!(
            text.contains("\n[network]\nactivity_log = \"true\"\n"),
            "{text}"
        );
        let back = Permissions::parse(&text);
        assert_eq!(back, p);
        assert!(back.activity_logged("org.y"));
    }

    #[test]
    fn network_access_and_block_rules_round_trip() {
        let mut p = Permissions {
            blocked: crate::firewall::parse_rules("203.0.113.0/24, 2001:db8::/32 udp"),
            ..Permissions::default()
        };
        assert!(p.network_allowed("org.x"));
        let app = p.apps.entry("org.x".into()).or_default();
        app.network_off = true;
        app.blocked = crate::firewall::parse_rules("192.0.2.7 tcp 443");
        let text = p.format();
        assert!(
            text.contains("\n[network]\nblock = \"203.0.113.0/24, 2001:db8::/32 udp\"\n"),
            "{text}"
        );
        assert!(
            text.contains("network = \"false\"\nblock = \"192.0.2.7 tcp 443\"\n"),
            "{text}"
        );
        let back = Permissions::parse(&text);
        assert_eq!(back, p);
        assert!(!back.network_allowed("org.x"));
        assert!(back.network_allowed("org.y"));
        let rules: Vec<String> = back.blocked_for("org.x").map(|r| r.to_string()).collect();
        assert_eq!(
            rules,
            ["203.0.113.0/24", "2001:db8::/32 udp", "192.0.2.7 tcp 443"]
        );
        assert_eq!(back.blocked_for("org.y").count(), 2);
        // Nothing set: no table, no app entry.
        assert!(!Permissions::default().format().contains("[network]"));
    }

    #[test]
    fn background_activity_follows_the_app_then_the_exemption_then_the_default() {
        let app = |own: &str| format!("[app.\"org.x\"]\n{own}");
        let restrict = "[default]\nversion = \"3\"\nbackground = \"restricted\"\n";
        let component = Some(prefix::microg::INSTALLER);
        for (default, own, installer, restricted) in [
            ("", "", None, false),
            ("", "background = \"restricted\"\n", None, true),
            (restrict, "", None, true),
            (restrict, "", component, false),
            (restrict, "background = \"allowed\"\n", None, false),
            // The user's own choice wins over the exemption.
            (restrict, "background = \"restricted\"\n", component, true),
        ] {
            let p = Permissions::parse(&format!("{default}{}", app(own)));
            assert_eq!(
                p.background_restricted("org.x", installer),
                restricted,
                "{default}{own}{installer:?}"
            );
            let text = p.format();
            assert_eq!(
                text.contains("\nbackground = "),
                !(default.is_empty() && own.is_empty())
            );
            let back = Permissions::parse(&text);
            assert_eq!(back.default_background_restricted, !default.is_empty());
            assert_eq!(back.background_restricted("org.x", installer), restricted);
        }
        // An app with no entry follows the default too.
        let p = Permissions::parse(restrict);
        assert!(p.background_restricted("org.unlisted", None));
        assert!(!p.background_restricted(prefix::microg::PACKAGES[0], component));
    }

    #[test]
    fn round_trips_through_text() {
        let mut p = Permissions {
            new_requests: NewRequests::Ask,
            stand_in: Place {
                name: "Tōkyō \"centre\"".into(),
                latitude: 35.6812,
                longitude: 139.7671,
            },
            ..Permissions::default()
        };
        p.apps
            .entry("com.example.maps".into())
            .or_default()
            .declared = vec![Group::Location, Group::Notifications];
        p.set_grant("com.example.maps", Group::Location, Some(Grant::Allow));
        p.set_grant(
            "com.example.maps",
            Group::Notifications,
            Some(Grant::DenyFixed),
        );
        p.set_grant("org.x", Group::Contacts, Some(Grant::Private));
        p.apps.entry("org.x".into()).or_default().full_access = true;
        p.apps.entry("org.x".into()).or_default().install_packages = true;
        p.apps.entry("org.x".into()).or_default().vpn = true;
        p.apps.entry("org.x".into()).or_default().background = Some(BackgroundActivity::Restrict);
        p.apps.entry("org.x".into()).or_default().device = Identity::from_key("droiduin");
        p.default_device = Identity::from_key("pixel_9").unwrap();
        p.window_defaults = WindowDefaults {
            size: (500, 800),
            mode: SizeMode::Ratio(9, 21),
            remember: false,
            title_bar: TitleBar::Desktop,
            back: crate::window::BackKeys {
                alt_left: false,
                ..Default::default()
            },
        };
        p.apps.entry("org.x".into()).or_default().window = Some(SizeMode::Ratio(16, 9));
        p.set_max_heap("org.x", 2048);
        p.set_full_logs_until("org.x", Some(1_800_000_000));
        p.apps.entry("org.x".into()).or_default().links_off = true;
        p.apps.entry("org.x".into()).or_default().touch_input = true;
        p.apps.entry("org.x".into()).or_default().key_mapping = true;
        p.apps.entry("org.x".into()).or_default().key_hints = true;
        p.apps.entry("org.x".into()).or_default().key_edit = 1_700_000_000_123;
        p.apps.entry("org.x".into()).or_default().key_layout =
            KeyLayout::parse("9:16 A@0.25,0.8 SPACE@0.5,0.9");
        p.apps.entry("org.x".into()).or_default().night_mode = Some(NightMode::Light);
        p.apps.entry("org.x".into()).or_default().density_factor = Some(1.25);
        p.apps.entry("org.x".into()).or_default().render_scale = Some(2.0);
        p.apps
            .entry("com.example.maps".into())
            .or_default()
            .link_hosts = vec!["maps.example".into(), "*.example.org".into()];
        p.persist_document(
            "org.x",
            DocumentGrant {
                path: "/home/u/Manga \"x\"".into(),
                tree: true,
                write: true,
                time_ms: 5,
            },
        );
        p.set_folder(
            Folder::Download,
            Mapping::Folder("/home/u/Down \"x\"".into()),
        );
        p.set_folder(Folder::Music, Mapping::Unmapped);
        p.set_folder(Folder::Movies, Mapping::Default);
        let text = p.format();
        assert!(
            text.contains("[storage]\ndownload = \"/home/u/Down \\\"x\\\"\"\nmusic = \"none\"\n"),
            "{text}"
        );
        assert!(text.contains("[app.\"com.example.maps\"]\ndeclared = \"location notifications\"\nlocation = \"allow\"\nnotifications = \"deny_fixed\"\n"), "{text}");
        assert_eq!(Permissions::parse(&text), p);
        assert_eq!(p.grant("org.x", Group::Contacts), Some(Grant::Private));
        assert_eq!(p.grant("org.x", Group::Location), None);
        assert!(p.full_access("org.x") && !p.full_access("com.example.maps"));
        assert!(p.install_packages("org.x") && !p.install_packages("com.example.maps"));
        assert!(p.vpn("org.x") && !p.vpn("com.example.maps"));
        assert!(p.touch_input("org.x") && !p.touch_input("com.example.maps"));
        assert!(text.contains("\ntouch_input = \"true\"\n"), "{text}");
        assert!(text.contains("\nnight_mode = \"light\"\n"), "{text}");
        assert!(
            text.contains(
                "\nkey_mapping = \"true\"\nkey_hints = \"true\"\n\
                 key_layout = \"9:16 A@0.25,0.8 SPACE@0.5,0.9\"\n\
                 key_edit = \"1700000000123\"\n"
            ),
            "{text}"
        );
        assert_eq!(p.key_mapping("org.x").map(|l| l.taps.len()), Some(2));
        assert!(p.key_hints("org.x") && p.key_mapping("com.example.maps").is_none());
        assert_eq!(p.key_edit("org.x"), 1_700_000_000_123);
        assert_eq!(p.key_edit("com.example.maps"), 0);
        assert!(
            text.contains("\ndensity_factor = \"1.25\"\nrender_scale = \"2\"\n"),
            "{text}"
        );
        assert!(p.background_restricted("org.x", None));
        assert!(!p.background_restricted("com.example.maps", None));
        assert!(text.contains("\nbackground = \"restricted\"\n"), "{text}");
        assert_eq!(p.folder(Folder::Movies), Mapping::Default);
        assert!(text.contains("\ndevice = \"pixel_9\"\n"), "{text}");
        assert!(text.contains("\nmax_heap = \"2048\"\n"), "{text}");
        assert!(
            text.contains("\nfull_logs_until = \"1800000000\"\n"),
            "{text}"
        );
        assert_eq!(
            (p.max_heap("org.x"), p.max_heap("com.example.maps")),
            (2048, 512)
        );
        assert_eq!(p.device("org.x"), Identity::Droiduin);
        assert_eq!(p.device("com.example.maps").key(), "pixel_9");
        // A file from before the default existed, or naming a profile since dropped:
        // Droiduin's own.
        for default in ["", "device = \"gone\"\n"] {
            let old = Permissions::parse(&format!("[default]\nversion = \"3\"\n{default}"));
            assert_eq!(old.device("org.x"), Identity::Droiduin);
        }
        assert!(
            text.contains(
                "\nwindow_size = \"500x800\"\nwindow_mode = \"ratio:9:21\"\nwindow_remember = \"false\"\ntitle_bar = \"desktop\"\nback_alt_left = \"false\"\n"
            ),
            "{text}"
        );
        assert!(text.contains("\nwindow = \"ratio:16:9\"\n"), "{text}");
        assert_eq!(p.window("org.x"), SizeMode::Ratio(16, 9));
        // Apps without their own mode take the default one.
        assert_eq!(p.window("com.example.maps"), SizeMode::Ratio(9, 21));
        assert_eq!(p.own_window("com.example.maps"), None);
        // The default lists aren't written.
        assert!(!text.contains("[window_"), "{text}");
        assert!(
            text.contains("\"/home/u/Manga \\\"x\\\"\" = \"tree write 5\"\n"),
            "{text}"
        );
        assert_eq!(p.documents("org.x").len(), 1);
        assert!(
            p.clone()
                .release_document("org.x", Path::new("/home/u/Manga \"x\""))
        );
    }

    #[test]
    fn max_heap_keeps_only_raised_choices() {
        let p = Permissions::parse(
            "[app.\"a\"]\nmax_heap = \"4096\"\n[app.\"b\"]\nmax_heap = \"512\"\n\
             [app.\"c\"]\nmax_heap = \"1500\"\n",
        );
        assert_eq!(p.apps["a"].max_heap, Some(4096));
        assert_eq!((p.apps["b"].max_heap, p.apps["c"].max_heap), (None, None));
        let mut p = p;
        p.set_max_heap("a", 512);
        assert_eq!(p.apps["a"].max_heap, None);
        assert!(!p.format().contains("max_heap"));
    }

    #[test]
    fn window_modes_take_precedence() {
        let mut p = Permissions::default();
        assert_eq!(p.window("a"), SizeMode::Auto);
        p.window_defaults.mode = SizeMode::Resizable;
        assert_eq!(p.window("a"), SizeMode::Resizable);
        // An app's explicit Automatic beats the default mode.
        p.apps.entry("a".into()).or_default().window = Some(SizeMode::Auto);
        assert_eq!(p.window("a"), SizeMode::Auto);
        assert_eq!(p.own_window("a"), Some(SizeMode::Auto));
        let back = Permissions::parse(&p.format());
        assert_eq!(back.window("a"), SizeMode::Auto);
        assert_eq!(back.window("b"), SizeMode::Resizable);
    }

    #[test]
    fn window_presets_round_trip_and_migrate() {
        use crate::window::WindowPreset;
        let mut p = Permissions::default();
        p.window_presets.ratios.push(WindowPreset {
            name: "Cinema \"wide\"".into(),
            dims: (21, 9),
            shown: true,
        });
        p.window_presets.sizes[3].shown = false;
        p.window_presets.sizes.swap(0, 1);
        let text = p.format();
        assert!(
            text.contains(
                "\n[window_sizes]\n\"390x910\" = \"show Tall phone\"\n\"450x800\" = \"show Phone\"\n\
                 \"720x960\" = \"show Tablet\"\n\"1024x576\" = \"hide Landscape\"\n"
            ),
            "{text}"
        );
        assert!(
            text.contains("\"16:9\" = \"show\"\n\"21:9\" = \"show Cinema \\\"wide\\\"\"\n"),
            "{text}"
        );
        assert_eq!(Permissions::parse(&text), p);
        // An empty table is an empty list; a missing one the defaults.
        let empty = Permissions::parse("[window_ratios]\n");
        assert!(empty.window_presets.ratios.is_empty());
        assert_eq!(
            empty.window_presets.sizes,
            WindowPresets::defaults(PresetKind::Size)
        );
        assert!(empty.format().contains("\n[window_ratios]\n"));
        // Files of earlier versions: named sizes, modes by value.
        let old = Permissions::parse(
            "[default]\nwindow_size = \"tablet\"\n[app.\"a\"]\nwindow = \"size:420x900\"\n",
        );
        assert_eq!(old.window_defaults.size, (720, 960));
        assert_eq!(old.window("a"), SizeMode::Size(420, 900));
        assert_eq!(old.window_presets.label(old.window("a")), "420 × 900");
        assert_eq!(old.window("b"), SizeMode::Auto);
    }

    #[test]
    fn app_locales_round_trip() {
        let mut p = Permissions::default();
        let app = p.apps.entry("org.x".into()).or_default();
        app.locales = vec!["de-DE".into(), "fr".into()];
        app.locale_config = Some(Vec::new());
        p.apps.entry("org.y".into()).or_default().locale_config =
            Some(vec!["en".into(), "sr-Latn".into()]);
        let text = p.format();
        assert!(
            text.contains("[app.\"org.x\"]\nlocales = \"de-DE,fr\"\nlocale_config = \"\"\n"),
            "{text}"
        );
        let back = Permissions::parse(&text);
        assert_eq!(back, p);
        assert_eq!(back.locales("org.x"), ["de-DE", "fr"]);
        assert_eq!(back.locales("org.y"), [] as [&str; 0]);
        assert_eq!(back.locale_config("org.x"), Some(&[][..]));
        assert_eq!(back.locale_config("org.y").unwrap(), ["en", "sr-Latn"]);
        assert_eq!(back.locale_config("org.z"), None);
        // Bad tags never reach apps: the whole value is dropped.
        let bad = Permissions::parse(
            "[app.\"a\"]\nlocales = \"de,\\\"x\\\"\"\nlocale_config = \"en,,fr\"\n",
        );
        assert!(bad.locales("a").is_empty());
        assert_eq!(bad.locale_config("a"), None);
    }

    #[test]
    fn locale_tags_parse_strictly() {
        assert_eq!(parse_locale_tags(""), Some(vec![]));
        assert_eq!(
            parse_locale_tags("en-US,zh-Hant-TW,en-us,es-419").unwrap(),
            ["en-US", "zh-Hant-TW", "es-419"]
        );
        for bad in [",", "en,", "-en", "en--US", "en US", "de;rm -rf", "é"] {
            assert_eq!(parse_locale_tags(bad), None, "{bad}");
        }
    }

    #[test]
    fn earlier_shared_private_answers_become_allow() {
        // Version 1 (no version): "private" was the shared store for the calendar, contacts
        // and call log.
        let v1 = "[app.\"a.b\"]\ncalendar = \"private\"\ncontacts = \"private\"\n\
                  location = \"private\"\n\
                  [app.\"c.d\"]\ncalendar = \"deny\"\nmoving_calendars = \"true\"\n";
        let p = Permissions::parse(v1);
        assert_eq!(p.grant("a.b", Group::Calendar), Some(Grant::Allow));
        assert_eq!(p.grant("a.b", Group::Contacts), Some(Grant::Allow));
        // Stand-in data stays private.
        assert_eq!(p.grant("a.b", Group::Location), Some(Grant::Private));
        assert_eq!(p.grant("c.d", Group::Calendar), Some(Grant::Deny));
        assert!(p.moving("c.d", Group::Calendar));
        // Version 2: the calendar's "private" was the app's own already, the contacts' and
        // call log's not yet.
        let v2 = "[default]\nversion = \"2\"\n[app.\"a.b\"]\ncalendar = \"private\"\n\
                  contacts = \"private\"\ncall_log = \"private\"\n";
        let p = Permissions::parse(v2);
        assert_eq!(p.grant("a.b", Group::Calendar), Some(Grant::Private));
        assert_eq!(p.grant("a.b", Group::Contacts), Some(Grant::Allow));
        assert_eq!(p.grant("a.b", Group::CallLog), Some(Grant::Allow));
        // Written back as version 3, where "private" is the app's own store: read again,
        // nothing changes, and a private answer given since stays private.
        let mut p = Permissions::parse(&p.format());
        assert!(p.format().contains("[default]\nversion = \"3\"\n"));
        assert_eq!(p.grant("a.b", Group::Contacts), Some(Grant::Allow));
        p.set_grant("e.f", Group::Contacts, Some(Grant::Private));
        p.apps.entry("e.f".into()).or_default().moving = vec![Group::Contacts, Group::CallLog];
        let p = Permissions::parse(&p.format());
        assert_eq!(p.grant("a.b", Group::Contacts), Some(Grant::Allow));
        assert_eq!(p.grant("e.f", Group::Contacts), Some(Grant::Private));
        assert!(p.moving("e.f", Group::CallLog) && !p.moving("e.f", Group::Calendar));
    }

    #[test]
    fn stores_of_droiduin_offer_shared_and_private() {
        for g in [Group::Calendar, Group::Contacts, Group::CallLog] {
            assert_eq!(g.choices(), &[Grant::Allow, Grant::Private, Grant::Deny]);
            assert!(g.has_private_store());
            // "Allow privately without asking" gives a store of the app's own.
            assert_eq!(
                g.default_grant(NewRequests::AllowPrivately),
                Some(Grant::Private)
            );
        }
        assert!(!Group::Location.has_private_store());
        assert_eq!(
            Group::store_of("android.permission.WRITE_CALL_LOG"),
            Some(Group::CallLog)
        );
        // Accounts reach no store.
        assert_eq!(Group::store_of("android.permission.GET_ACCOUNTS"), None);
        // Only an allowed app's store permissions reach the shared store.
        let uses = || {
            [
                "android.permission.READ_CALENDAR",
                "android.permission.READ_CONTACTS",
                "android.permission.GET_ACCOUNTS",
                "android.permission.INTERNET",
            ]
            .map(String::from)
            .to_vec()
        };
        let mut p = Permissions::default();
        let others = [
            "android.permission.GET_ACCOUNTS",
            "android.permission.INTERNET",
        ];
        assert_eq!(p.shared_store_uses("a.b", uses()), others);
        p.set_grant("a.b", Group::Calendar, Some(Grant::Private));
        p.set_grant("a.b", Group::Contacts, Some(Grant::Private));
        assert_eq!(p.shared_store_uses("a.b", uses()), others);
        p.set_grant("a.b", Group::Calendar, Some(Grant::Allow));
        p.set_grant("a.b", Group::Contacts, Some(Grant::Allow));
        assert_eq!(p.shared_store_uses("a.b", uses()), uses());
    }

    #[test]
    fn bad_values_are_skipped() {
        let p = Permissions::parse(
            "[default]\nnew_requests = \"maybe\"\nstand_in_location = \"91,0\"\n\
             [app.\"a.b\"]\nlocation = \"sometimes\"\nnope = \"allow\"\ncamera = 'deny'\n\
             [other]\nlocation = \"allow\"\n",
        );
        assert_eq!(p.new_requests, NewRequests::AllowPrivately);
        assert_eq!(p.stand_in, Place::default());
        assert_eq!(
            p.apps["a.b"].grants,
            BTreeMap::from([(Group::Camera, Grant::Deny)])
        );
    }

    #[test]
    fn groups_follow_aosp() {
        assert_eq!(
            Group::of("android.permission.ACCESS_COARSE_LOCATION"),
            Some(Group::Location)
        );
        assert_eq!(
            Group::of("android.permission.READ_MEDIA_IMAGES"),
            Some(Group::Storage)
        );
        assert_eq!(Group::of("android.permission.INTERNET"), None);
        for g in Group::ALL {
            assert_eq!(Group::from_key(g.key()), Some(g));
            assert!(
                PERMISSIONS.iter().any(|(_, pg)| *pg == g),
                "{g:?} has no permission"
            );
            let default = g.default_grant(NewRequests::AllowPrivately).unwrap();
            assert!(g.choices().contains(&default), "{g:?}");
        }
        assert_eq!(Group::Camera.default_grant(NewRequests::Ask), None);
        // Old apps got theirs without asking; the default's answer comes first.
        let ask = NewRequests::Ask;
        assert_eq!(Group::Camera.unasked_grant(ask, 23), None);
        assert_eq!(Group::Camera.unasked_grant(ask, 22), Some(Grant::Private));
        assert_eq!(
            Group::Notifications.choices(),
            &[Grant::Allow, Grant::Private, Grant::Deny]
        );
        assert_eq!(
            Group::Notifications.unasked_grant(ask, 32),
            Some(Grant::Allow)
        );
        assert_eq!(Group::Notifications.unasked_grant(ask, 33), None);
        let deny = NewRequests::Deny;
        assert_eq!(
            Group::Camera.unasked_grant(deny, 22),
            Some(Grant::DenyFixed)
        );
    }

    #[test]
    fn update_and_access_log_lock_and_save() {
        let dir = std::env::temp_dir().join(format!("permissions-{}", std::process::id()));
        let path = permissions_path(&dir);
        update(&path, |p| {
            p.set_grant("a.b", Group::Location, Some(Grant::Deny))
        })
        .unwrap();
        update(&path, |p| p.new_requests = NewRequests::Deny).unwrap();
        let p = Permissions::load(&path).unwrap();
        assert_eq!(p.grant("a.b", Group::Location), Some(Grant::Deny));
        assert_eq!(p.new_requests, NewRequests::Deny);

        let log = access_log_path(&dir);
        AccessLog::record(&log, "a.b", Group::Location, 5).unwrap();
        AccessLog::record(&log, "c.d", Group::Location, 7).unwrap();
        AccessLog::record(&log, "a.b", Group::Location, 9).unwrap();
        assert_eq!(
            AccessLog::load(&log).unwrap().apps["a.b"][&Group::Location],
            9
        );

        forget_app(&path, "a.b").unwrap();
        assert!(!Permissions::load(&path).unwrap().apps.contains_key("a.b"));
        let left = AccessLog::load(&log).unwrap();
        assert_eq!(left.apps.keys().collect::<Vec<_>>(), ["c.d"]);
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn a_link_host_is_chosen_for_one_app_at_a_time() {
        let mut p = Permissions::default();
        assert!(p.choose_link_host("a", "x.example", true).is_empty());
        p.choose_link_host("a", "y.example", true);
        p.choose_link_host("b", "z.example", true);
        // Choosing it again changes nothing.
        assert!(p.choose_link_host("a", "x.example", true).is_empty());
        assert_eq!(p.link_handling("a").1, ["x.example", "y.example"]);
        assert_eq!(p.choose_link_host("b", "x.example", true), ["a"]);
        assert_eq!(p.link_handling("a").1, ["y.example"]);
        assert_eq!(p.link_handling("b").1, ["z.example", "x.example"]);
        assert!(p.choose_link_host("b", "z.example", false).is_empty());
        assert_eq!(p.link_handling("b").1, ["x.example"]);
        p.set_open_links("b", false);
        assert_eq!(p.link_handling("b"), (false, &["x.example".to_owned()][..]));
        p.set_open_links("b", true);
        assert!(p.link_handling("b").0);
        assert_eq!(p.open_files("b"), None);
        p.set_open_files("b", false);
        let again = Permissions::parse(&p.format());
        assert_eq!(again.open_files("b"), Some(false));
    }

    #[test]
    fn reset_windows_clears_only_window_settings() {
        // Under target/, never /tmp.
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/settings-tests/windows-{}",
            std::process::id()
        ));
        let prefix = Prefix { root: root.clone() };
        let path = permissions_path(&root);
        let saved = update(&path, |p| {
            p.window_defaults.mode = SizeMode::Ratio(16, 9);
            p.window_defaults.size = (720, 960);
            p.window_presets.sizes.truncate(1);
            p.set_grant("a.b", Group::Location, Some(Grant::Allow));
            let a = p.apps.get_mut("a.b").unwrap();
            a.window = Some(SizeMode::Resizable);
            a.full_access = true;
            p.apps.entry("c.d".into()).or_default().window = Some(SizeMode::Size(300, 400));
        })
        .unwrap();
        for (package, remembered) in [("a.b", false), ("e.f", true), ("g.h", false)] {
            fs::create_dir_all(prefix.data_dir(package)).unwrap();
            fs::write(prefix.data_dir(package).join("kept"), "x").unwrap();
            if remembered {
                fs::write(prefix.window_size(package), "500 700 0").unwrap();
            }
        }
        let custom = custom_windows(&prefix, &saved);
        assert_eq!(
            custom.into_iter().collect::<Vec<_>>(),
            ["a.b", "c.d", "e.f"]
        );

        let after = update(&path, Permissions::reset_windows).unwrap();
        forget_window_sizes(&prefix).unwrap();
        assert!(custom_windows(&prefix, &after).is_empty());
        let mut want = saved;
        want.apps.values_mut().for_each(|a| a.window = None);
        // c.d had nothing else, so the file no longer lists it.
        want.apps.remove("c.d");
        assert_eq!(Permissions::load(&path).unwrap(), want);
        assert!(prefix.data_dir("e.f").join("kept").exists());
        fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn retain_and_reset_apps() {
        let dir = std::env::temp_dir().join(format!("permissions-retain-{}", std::process::id()));
        let path = permissions_path(&dir);
        let log = access_log_path(&dir);
        update(&path, |p| {
            for pkg in ["a.b", "c.d", "e.f"] {
                p.set_grant(pkg, Group::Location, Some(Grant::Allow));
            }
            let app = p.apps.get_mut("a.b").unwrap();
            app.window = Some(SizeMode::Resizable);
            app.full_access = true;
            app.locale_config = Some(vec!["fr".into()]);
            app.documents
                .push(DocumentGrant::parse("/x", "tree write 1").unwrap());
        })
        .unwrap();
        for pkg in ["a.b", "c.d", "e.f"] {
            AccessLog::record(&log, pkg, Group::Location, 1).unwrap();
        }

        retain_apps(&path, |p| p != "c.d").unwrap();
        let p = Permissions::load(&path).unwrap();
        assert_eq!(p.apps.keys().collect::<Vec<_>>(), ["a.b", "e.f"]);
        let left = AccessLog::load(&log).unwrap();
        assert_eq!(left.apps.keys().collect::<Vec<_>>(), ["a.b", "e.f"]);

        // Clear data: answers, kept documents and run-time locale config go; the hub's
        // choices stay.
        reset_app(&path, "a.b").unwrap();
        let app = &Permissions::load(&path).unwrap().apps["a.b"];
        assert!(app.grants.is_empty() && app.documents.is_empty());
        assert_eq!(app.locale_config, None);
        assert!(app.full_access);
        assert_eq!(app.window, Some(SizeMode::Resizable));
        let left = AccessLog::load(&log).unwrap();
        assert_eq!(left.apps.keys().collect::<Vec<_>>(), ["e.f"]);
        fs::remove_dir_all(&dir).unwrap();
    }
}
