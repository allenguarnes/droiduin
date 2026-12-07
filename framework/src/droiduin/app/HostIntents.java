package droiduin.app;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.util.Log;

/**
 * Activity intents for other apps or the system that the host desktop answers, since no
 * other Android app runs in this process:
 * <ul>
 * <li>{@code ACTION_VIEW} of a URI the app's own filters don't take (they win first) opens it
 * on the desktop: with the desktop portal's {@code OpenURI}, else {@code xdg-open}
 * ({@code natives/host_intents.rs}; the {@code droiduin.xdg_open} property names another
 * opener, for tests). Web links resolve to the desktop's browser ({@link HostBrowser}), and
 * so do intents addressed to it; a web link another installed app is verified for (App Links)
 * opens in that app instead ({@link ActivityTask}, through droiduin-system), though the
 * package manager still reports the browser for it. {@code ACTION_SENDTO mailto:} and
 * {@code ACTION_DIAL tel:} open on the desktop too. The desktop routes it to whatever
 * handles the scheme: the browser for {@code http}, the mail program, or another installed Droiduin app (whose desktop entry
 * claims {@code x-scheme-handler/} its schemes). {@code http}, {@code https}, {@code mailto} and {@code tel} always go; another
 * scheme only when a desktop program other than this app's own entry handles the link (asked
 * once per link without its query and fragment, of the sandbox's host process when
 * sandboxed), so that an app trying {@code market://} gets {@code ActivityNotFoundException}
 * and falls back to {@code https}, as on a device without a store. Another Droiduin app's
 * entry counts only when its filters take the link (host and path too, not just the scheme),
 * as on Android: the Facebook SDK refuses its browser login when another app takes its
 * {@code fbconnect://cct.<package>} redirect. Schemes naming the app's own data ({@code file},
 * {@code content}, {@code android.resource}) or a script ({@code javascript}, {@code data})
 * never leave the app. A link that comes back to this app (it is the desktop's default for
 * the scheme) arrives as a launch intent, which never goes to the host again, so nothing
 * loops;
 * <li>another installed app's launcher activity, which the app sees, starts that app
 * ({@link #launch}), as the hub's Launch does;
 * <li>{@code BluetoothAdapter.ACTION_REQUEST_ENABLE} and {@code ACTION_REQUEST_DISCOVERABLE}
 * are declined without asking, as a user saying no would: Bluetooth is always off;
 * <li>{@code ACTION_SEND} and {@code ACTION_SEND_MULTIPLE} are logged and dropped;
 * <li>{@code ACTION_CHOOSER} stands for its {@code EXTRA_INTENT}, which comes here before the
 * app's own filters ({@link ActivityTask}), and a PackageInstaller
 * session's confirmation ({@code CONFIRM_INSTALL}) for the app's
 * {@code ACTION_MANAGE_UNKNOWN_APP_SOURCES};
 * <li>{@code android.settings.*} ({@code Settings.ACTION_*}) intents open the matching page of
 * the hub ({@code droiduin-hub --page apps|app:<package>|preferences|developer|components|passwords|about})
 * for what Droiduin owns (apps, their notifications and permissions, Android settings, the
 * WebView component, credential providers), the
 * desktop's settings app at the matching module for what the desktop owns (Wi-Fi,
 * Bluetooth, display, language, sound, keyboard, power, location: {@code systemsettings} on
 * KDE, {@code gnome-control-center} on GNOME, when installed), and do nothing otherwise.
 * Location settings ({@code ACTION_LOCATION_SOURCE_SETTINGS}) open the hub's Privacy page,
 * where each app's location answer is, when the desktop has no location module or when the
 * app is allowed the real location but the machine has no location service: the app can't
 * turn location on, as on a phone whose user leaves it off, and the user is told why once
 * ({@link android.location.LocationManager#tellIfNoSource}).
 * "Display over other apps" ({@code ACTION_MANAGE_OVERLAY_PERMISSION}) opens nothing: it is
 * always granted, and the app returns at once.
 * Text-to-speech's settings and voice installs open the hub too ({@link TtsIntents}: the Speech
 * page, and the Components page at Natural voices).
 * </ul>
 * Programs start detached from the app, without the app's activation token (in the sandbox,
 * from its host process), and never in headless runs ({@code droiduin.headless}), except an
 * opener the {@code droiduin.xdg_open} property names, or a portal on the bus
 * {@code DROIDUIN_PORTAL_BUS} names: the test's own stand-ins. Tests replace
 * them with properties: {@code droiduin.xdg_open} (the URI opener),
 * {@code droiduin.hub} (the hub binary; default {@code <prefix>/bin/droiduin-hub}, else
 * {@code droiduin-hub} on {@code PATH}) and {@code droiduin.desktop_settings} (the desktop's
 * settings program, for the desktop {@code XDG_CURRENT_DESKTOP} names).
 * The package manager reports settings intents as resolving to Android's Settings app
 * ({@code com.android.settings}), and other such intents but web links, and the document
 * picker's ({@link DocumentPicker}), as resolving to Android's chooser activity, so apps that
 * check {@code resolveActivity} before starting one keep the feature. Apps that start the
 * component they got ({@code setComponent(intent.resolveActivity(pm))}) reach the same place:
 * those components stand for the intent itself ({@link #standsIn}). An APK install intent
 * resolves to Android's package installer, which {@link Installer} stands in for. Android's chooser for
 * several of the app's own activities is Droiduin's dialog ({@link #choose}).
 */
public final class HostIntents {
    private static final String TAG = "HostIntents";

    private HostIntents() {}

    /**
     * What {@code intent} resolves to on the host, or null if it handles no such intent;
     * {@code packageName} is the app asking, never its own handler.
     */
    static ResolveInfo resolve(Intent intent, String packageName) {
        if (Installer.handles(intent)) {
            return activity(Installer.COMPONENT.getPackageName(),
                    Installer.COMPONENT.getClassName());
        }
        Intent target = unwrap(intent);
        // A web link resolves to the browser, as to the default browser on Android.
        ResolveInfo browser = target == intent ? HostBrowser.resolve(intent) : null;
        if (browser != null) {
            return browser;
        }
        if (!handles(intent, packageName) && (target == null
                || !DocumentPicker.handles(target) && !TtsIntents.handles(target))) {
            return null;
        }
        String action = intent.getAction();
        if (action != null && action.startsWith(SETTINGS_PREFIX)) {
            // Android's Settings app, as on a device; the app details page by its AOSP name.
            return activity(SETTINGS_PACKAGE,
                    action.equals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            ? SETTINGS_PACKAGE + ".applications.InstalledAppDetails"
                            : SETTINGS_PACKAGE + ".Settings");
        }
        return resolver();
    }

    /** Android's {@code ResolverActivity}, which asks which activity takes an intent. */
    static ResolveInfo resolver() {
        return activity(RESOLVER.getPackageName(), RESOLVER.getClassName());
    }

    private static ResolveInfo activity(String packageName, String name) {
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = packageName;
        ActivityInfo info = new ActivityInfo();
        info.applicationInfo = app;
        info.packageName = packageName;
        info.name = name;
        info.exported = true;
        ResolveInfo ri = new ResolveInfo();
        ri.activityInfo = info;
        ri.isDefault = true;
        return ri;
    }

    private static final android.content.ComponentName RESOLVER =
            new android.content.ComponentName("android",
                    "com.android.internal.app.ResolverActivity");
    private static final String SETTINGS_PACKAGE = "com.android.settings";

    /**
     * Whether {@code component} is one {@link #resolve} reports (Android's resolver or
     * chooser, its Settings app, or its package installer): started explicitly, as apps do with what
     * {@code resolveActivity} returned, it stands for the intent's action and data, as those
     * activities on Android read them.
     */
    static boolean standsIn(android.content.ComponentName component) {
        return component != null && (component.equals(RESOLVER)
                || component.equals(Installer.COMPONENT)
                || component.getPackageName().equals(SETTINGS_PACKAGE)
                || component.getPackageName().equals("android") && component.getClassName()
                        .equals("com.android.internal.app.ChooserActivity"));
    }

    /**
     * Android's resolver for several of the app's own activities that take an intent of
     * {@code action}: Droiduin's dialog, outside the app (in the sandbox, its host process),
     * one row per label. Blocks until the user answers: the label's index, -1 if dismissed.
     */
    static int choose(String action, String[] labels) {
        return nativeChooseActivity(action, labels);
    }

    private static native int nativeChooseActivity(String action, String[] labels);

    /**
     * Hands {@code intent} to the host; false if the host handles no such intent.
     * {@code packageName} is the app starting it, never its own handler.
     */
    static boolean start(Intent intent, String packageName) {
        Intent target = unwrap(intent);
        if (target == null || !handles(target, packageName)) {
            return false;
        }
        String action = target.getAction();
        if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            Log.i(TAG, "Sharing is not supported on the host; dropped " + target);
            return true;
        }
        if (action != null && BLUETOOTH_REQUESTS.contains(action)) {
            Log.i(TAG, "Bluetooth stays off; declined " + action);
            return true;
        }
        if (action != null && action.startsWith(SETTINGS_PREFIX)) {
            openSettings(target, packageName);
            return true;
        }
        open(target.getData().toString());
        return true;
    }

    /**
     * Opens {@code uri} on the desktop: with the {@code droiduin.xdg_open} stand-in, else
     * through the portal or {@code xdg-open} ({@link #nativeOpenUri}; in the sandbox, its host
     * process).
     */
    private static void open(String uri) {
        String standIn = System.getProperty("droiduin.xdg_open");
        if (standIn != null) {
            Log.i(TAG, "Opening " + uri + " with " + standIn);
            run(new String[] {"open", uri}, true, standIn, uri);
            return;
        }
        String portalBus = System.getenv("DROIDUIN_PORTAL_BUS");
        if ("1".equals(System.getProperty("droiduin.headless"))
                && (portalBus == null || portalBus.isEmpty())) {
            Log.i(TAG, "Headless: not opening " + uri);
            return;
        }
        Log.i(TAG, "Opening " + uri + " on the desktop");
        String socket = System.getenv("DROIDUIN_HOST_SOCKET");
        if (socket != null && !socket.isEmpty()) {
            askHost(socket, new String[] {"open", uri});
        } else {
            nativeOpenUri(uri);
        }
    }

    /**
     * Hands {@code uri} to the desktop portal's {@code OpenURI}, else (no portal) to
     * {@code xdg-open}, in the background ({@code crate::open_uri}).
     */
    private static native void nativeOpenUri(String uri);

    private static final String SETTINGS_PREFIX = "android.settings.";

    /**
     * Starts installed app {@code packageName} ({@code droiduin run --log}); in the sandbox
     * the host checks that the app sees it.
     */
    static void launch(String packageName) {
        String exe;
        try {
            exe = droiduin.runtime.ProcessLauncher.droiduin();
        } catch (java.io.IOException e) {
            exe = "droiduin";
        }
        Log.i(TAG, "Launching " + packageName);
        run(new String[] {"launch", packageName}, false, exe, "run", "--log", packageName);
    }

    /** Requests to turn Bluetooth on, declined: the adapter is always off. */
    private static final java.util.Set<String> BLUETOOTH_REQUESTS = java.util.Set.of(
            android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE,
            android.bluetooth.BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);

    /** A settings intent: the hub page or desktop module it names, else nothing. */
    private static void openSettings(Intent intent, String packageName) {
        String action = intent.getAction().substring(SETTINGS_PREFIX.length());
        if (action.equals("action.MANAGE_OVERLAY_PERMISSION")) {
            // Always granted (Settings.canDrawOverlays): nothing to show. The app gets
            // RESULT_CANCELED, as from Android's page, which sets no result; apps check
            // canDrawOverlays again on return.
            Log.i(TAG, "Display over other apps is always allowed; nothing to open");
            return;
        }
        String page = hubPage(action, intent, packageName);
        if (page != null) {
            openHub(page, intent.getAction());
            return;
        }
        String[] desktop = desktopSettings(action);
        if (desktop == null) {
            Log.i(TAG, "No settings page for " + intent.getAction() + " here; ignored");
            return;
        }
        Log.i(TAG, "Opening desktop settings " + desktop[1] + " with " + desktop[0]);
        run(new String[] {"settings", desktop[0], desktop[1]}, false, desktop);
    }

    /** Opens app {@code packageName}'s page in the hub (the title bar's App info). */
    public static void openAppInfo(String packageName) {
        openHub("app:" + packageName, "App info");
    }

    /** Opens the hub at {@code page}, for {@code why} (logged). */
    static void openHub(String page, String why) {
        String hub = hub();
        if (hub == null) {
            Log.i(TAG, "No droiduin-hub for " + why + "; ignored");
            return;
        }
        Log.i(TAG, "Opening hub page " + page + " with " + hub);
        run(new String[] {"hub", page}, false, hub, "--page", page);
    }

    /**
     * The hub page for a settings action (without its prefix), or null. An app's page is for
     * {@code packageName}, the app asking, when the intent names a package it doesn't see or
     * a preinstalled system package the hub has no page for (Android's own, as Business
     * Calendar's Calendar Storage): its page in the hub is where the user changes what the app
     * may do.
     */
    private static String hubPage(String action, Intent intent, String packageName) {
        return switch (action) {
            case "APPLICATION_DETAILS_SETTINGS", "APP_NOTIFICATION_SETTINGS",
                    "CHANNEL_NOTIFICATION_SETTINGS", "APP_NOTIFICATION_BUBBLE_SETTINGS",
                    "APP_LOCALE_SETTINGS", "APP_OPEN_BY_DEFAULT_SETTINGS",
                    "action.MANAGE_WRITE_SETTINGS",
                    "MANAGE_APP_ALL_FILES_ACCESS_PERMISSION", "MANAGE_UNKNOWN_APP_SOURCES",
                    "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", "REQUEST_SCHEDULE_EXACT_ALARM",
                    "MANAGE_APP_USE_FULL_SCREEN_INTENT" -> {
                String pkg = packageOf(intent);
                yield pkg == null ? "apps" : "app:" + (sees(pkg, packageName)
                        && !InstalledPackages.preinstalled(pkg) ? pkg : packageName);
            }
            case "APPLICATION_SETTINGS", "MANAGE_APPLICATIONS_SETTINGS",
                    "MANAGE_ALL_APPLICATIONS_SETTINGS", "MANAGE_DEFAULT_APPS_SETTINGS",
                    "IGNORE_BATTERY_OPTIMIZATION_SETTINGS", "NOTIFICATION_SETTINGS",
                    "MANAGE_ALL_FILES_ACCESS_PERMISSION" -> "apps";
            case "LOCATION_SOURCE_SETTINGS" ->
                    noLocationService() || desktopSettings(action) == null ? "privacy" : null;
            case "SETTINGS" -> "preferences";
            case "APPLICATION_DEVELOPMENT_SETTINGS" -> "developer";
            case "DEVICE_INFO_SETTINGS" -> "about";
            case "WEBVIEW_SETTINGS" -> "components";
            // Without a provider's own package (CredentialProviders handles that one).
            case "CREDENTIAL_PROVIDER" -> "passwords";
            default -> null;
        };
    }

    /**
     * Whether this app is allowed the real location but the machine has no location service;
     * if so, the user is told (once per process).
     */
    private static boolean noLocationService() {
        android.app.Application app = android.app.ActivityThread.currentApplication();
        android.location.LocationManager lm = app != null
                ? app.getSystemService(android.location.LocationManager.class) : null;
        return lm != null && lm.tellIfNoSource();
    }

    /** Whether app {@code packageName} sees installed package {@code pkg} (or is it). */
    private static boolean sees(String pkg, String packageName) {
        if (pkg.equals(packageName)) {
            return true;
        }
        android.app.Application app = android.app.ActivityThread.currentApplication();
        try {
            return app != null && app.getPackageManager().getPackageInfo(pkg, 0) != null;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** The package an app settings intent is about: {@code package:} data or the extra. */
    private static String packageOf(Intent intent) {
        Uri data = intent.getData();
        if (data != null && "package".equals(data.getScheme())
                && data.getSchemeSpecificPart() != null
                && !data.getSchemeSpecificPart().isEmpty()) {
            return data.getSchemeSpecificPart();
        }
        String pkg = intent.getStringExtra(android.provider.Settings.EXTRA_APP_PACKAGE);
        return pkg != null && !pkg.isEmpty() ? pkg : null;
    }

    /**
     * The desktop settings command (program, module) for a settings action the desktop owns,
     * or null: an action it has no module for, an unknown desktop, or no settings program.
     */
    private static String[] desktopSettings(String action) {
        // KDE Plasma module, GNOME panel.
        String[] modules = switch (action) {
            case "WIFI_SETTINGS", "WIRELESS_SETTINGS", "WIFI_IP_SETTINGS",
                    "DATA_ROAMING_SETTINGS", "NETWORK_OPERATOR_SETTINGS", "AIRPLANE_MODE_SETTINGS", "VPN_SETTINGS",
                    "panel.action.INTERNET_CONNECTIVITY", "panel.action.WIFI" ->
                    new String[] {"kcm_networkmanagement", "wifi"};
            case "BLUETOOTH_SETTINGS" -> new String[] {"kcm_bluetooth", "bluetooth"};
            case "DISPLAY_SETTINGS", "NIGHT_DISPLAY_SETTINGS" ->
                    new String[] {"kcm_kscreen", "display"};
            case "LOCALE_SETTINGS" -> new String[] {"kcm_regionandlang", "region"};
            case "SOUND_SETTINGS", "panel.action.VOLUME" ->
                    new String[] {"kcm_pulseaudio", "sound"};
            case "INPUT_METHOD_SETTINGS", "HARD_KEYBOARD_SETTINGS" ->
                    new String[] {"kcm_keyboard", "keyboard"};
            case "BATTERY_SAVER_SETTINGS" ->
                    new String[] {"kcm_powerdevilprofilesconfig", "power"};
            case "LOCATION_SOURCE_SETTINGS" -> new String[] {null, "location"};
            default -> null;
        };
        if (modules == null) {
            return null;
        }
        String desktops = System.getenv("XDG_CURRENT_DESKTOP");
        int which = -1;
        String program = null;
        for (String d : (desktops != null ? desktops : "").split(":")) {
            if (d.equals("KDE")) {
                which = 0;
                program = "systemsettings";
                break;
            }
            if (d.equals("GNOME")) {
                which = 1;
                program = "gnome-control-center";
                break;
            }
        }
        if (which < 0 || modules[which] == null) {
            return null;
        }
        String override = System.getProperty("droiduin.desktop_settings");
        if (override != null) {
            program = override;
        } else if (onPath(program) == null) {
            return null;
        }
        return new String[] {program, modules[which]};
    }

    /** The hub binary: the property, the prefix's, else one on {@code PATH}; null if none. */
    private static String hub() {
        String hub = System.getProperty("droiduin.hub");
        if (hub != null) {
            return hub;
        }
        java.io.File installed = new java.io.File(
                android.os.Environment.prefixDataDirectory().getParentFile(), "bin/droiduin-hub");
        if (installed.canExecute()) {
            return installed.getPath();
        }
        return onPath("droiduin-hub");
    }

    /** {@code program}'s path in a {@code PATH} directory, or null. */
    private static String onPath(String program) {
        String path = System.getenv("PATH");
        for (String dir : (path != null ? path : "").split(":")) {
            java.io.File f = new java.io.File(dir.isEmpty() ? "." : dir, program);
            if (f.isFile() && f.canExecute()) {
                return f.getPath();
            }
        }
        return null;
    }

    /**
     * Starts {@code command} detached: output discarded, errors to ours, and without the
     * app's launch activation token, which is spent (the child's window gets none).
     * Headless runs ({@code droiduin.headless}: tests, the survey) start nothing unless it is
     * a test's {@code standIn}. In the
     * sandbox the host process ({@code DROIDUIN_HOST_SOCKET}) starts it instead, from
     * {@code hostRequest}, so it runs with the user's access rather than the app's.
     */
    private static void run(String[] hostRequest, boolean standIn, String... command) {
        if (!standIn && "1".equals(System.getProperty("droiduin.headless"))) {
            Log.i(TAG, "Headless: not running " + String.join(" ", command));
            return;
        }
        String socket = System.getenv("DROIDUIN_HOST_SOCKET");
        if (socket != null && !socket.isEmpty()) {
            askHost(socket, hostRequest);
            return;
        }
        ProcessBuilder pb = new ProcessBuilder(command)
                .redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.INHERIT);
        pb.environment().remove("XDG_ACTIVATION_TOKEN");
        pb.environment().remove("DESKTOP_STARTUP_ID");
        try {
            pb.start();
        } catch (java.io.IOException e) {
            Log.w(TAG, "Cannot run " + command[0] + ": " + e);
        }
    }

    /** Sends {@code request} to the sandbox's host process (NUL-separated strings). */
    private static void askHost(String socket, String[] request) {
        try (java.nio.channels.SocketChannel ch = java.nio.channels.SocketChannel.open(
                java.net.UnixDomainSocketAddress.of(socket))) {
            StringBuilder sb = new StringBuilder();
            for (String s : request) {
                sb.append(s).append('\0');
            }
            ch.write(java.nio.ByteBuffer.wrap(
                    sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            ch.shutdownOutput();
            String reply = new String(java.nio.channels.Channels.newInputStream(ch).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            if (!reply.equals("ok")) {
                Log.w(TAG, "The host refused " + request[0] + ": " + reply);
            }
        } catch (java.io.IOException e) {
            Log.w(TAG, "Cannot reach the host for " + request[0] + ": " + e);
        }
    }

    private static boolean handles(Intent intent, String packageName) {
        Intent target = unwrap(intent);
        if (target == null) {
            return false;
        }
        if (target.getComponent() != null) {
            return HostBrowser.resolve(target) != null;
        }
        String action = target.getAction();
        if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action)
                || (action != null && BLUETOOTH_REQUESTS.contains(action))
                || (action != null && action.startsWith(SETTINGS_PREFIX))) {
            return true;
        }
        Uri data = target.getData();
        String scheme = data != null ? data.getScheme() : null;
        if (scheme == null || action == null) {
            return false;
        }
        scheme = scheme.toLowerCase(java.util.Locale.ROOT);
        return switch (action) {
            case Intent.ACTION_VIEW -> switch (scheme) {
                case "http", "https", "mailto", "tel" -> true;
                default -> leavesApp(scheme) && desktopHandles(data, packageName);
            };
            case Intent.ACTION_SENDTO -> scheme.equals("mailto");
            case Intent.ACTION_DIAL -> scheme.equals("tel");
            default -> false;
        };
    }

    /** Whether the desktop has a program for each link asked about, for this process. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Boolean> sHandled =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Whether a desktop program other than {@code packageName}'s own entry opens
     * {@code uri}: an entry claiming {@code x-scheme-handler/<scheme>}, or one
     * mimeapps.list associates with it, unless it is another Droiduin app whose filters
     * don't take the link. Asked once per link without its query and fragment (which
     * filters don't look at).
     */
    private static boolean desktopHandles(Uri uri, String packageName) {
        String link = uri.toString();
        int end = link.length();
        for (char c : new char[] {'?', '#'}) {
            int i = link.indexOf(c);
            if (i >= 0 && i < end) {
                end = i;
            }
        }
        return sHandled.computeIfAbsent(link.substring(0, end), l -> {
            boolean found = nativeHasHandler(l, packageName);
            Log.i(TAG, (found ? "The desktop opens " : "No desktop program opens ") + l);
            return found;
        });
    }

    private static native boolean nativeHasHandler(String uri, String packageName);

    /**
     * Whether a URI of {@code scheme} (lower case) may go to the desktop: a well-formed scheme
     * (RFC 3986: a letter, then letters, digits, {@code +}, {@code -} or {@code .}) that names
     * neither the app's own data nor a script. The sandbox's host process applies the same rule.
     */
    private static boolean leavesApp(String scheme) {
        switch (scheme) {
            case "file", "content", "android.resource", "javascript", "data":
                return false;
            default:
                break;
        }
        if (scheme.isEmpty() || scheme.charAt(0) < 'a' || scheme.charAt(0) > 'z') {
            return false;
        }
        for (int i = 1; i < scheme.length(); i++) {
            char c = scheme.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '+' || c == '-'
                    || c == '.')) {
                return false;
            }
        }
        return true;
    }

    /** {@code intent}, or what an {@code ACTION_CHOOSER} intent chooses for; null if none. */
    private static Intent unwrap(Intent intent) {
        if (Intent.ACTION_CHOOSER.equals(intent.getAction())) {
            return intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
        }
        if (CONFIRM_INSTALL.equals(intent.getAction())) {
            // The app's PackageInstaller session waits for the user (see PackageInstaller):
            // the app's page in the hub, with its "Install other apps" switch.
            return new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.fromParts("package", android.os.Process.myProcessName(), null));
        }
        return intent;
    }

    /** AOSP hidden {@code PackageInstaller.ACTION_CONFIRM_INSTALL}. */
    private static final String CONFIRM_INSTALL = "android.content.pm.action.CONFIRM_INSTALL";
}
