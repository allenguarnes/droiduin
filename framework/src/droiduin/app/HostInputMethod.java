package droiduin.app;

import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.provider.Settings;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodSubtype;

import droiduin.display.KeyboardLayouts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The desktop's input (its input method through Wayland's {@code zwp_text_input_v3}, which
 * fcitx5 and IBus serve, and the hardware keyboard) as the one input method Android apps
 * see: a system package ({@link #PACKAGE}) of the system uid, like the desktop's browser
 * ({@link HostBrowser}), with one {@code InputMethodService} ({@link #SERVICE}) that requires
 * {@code BIND_INPUT_METHOD} and has {@code android.view.im} meta-data, so
 * {@code queryIntentServices(android.view.InputMethod)} and the {@code InputMethodManager}
 * lists find it. It is the default and only enabled input method
 * ({@link #secureSetting}: {@code default_input_method}, {@code enabled_input_methods} and
 * the subtype keys, formatted as AOSP's {@code InputMethodSettings} writes them). Apps that
 * {@code checkNotNull} the default input method (uHabits' number dialog) need it.
 *
 * <p>Its subtypes are the desktop keyboard's layouts ({@link KeyboardLayouts}), one keyboard
 * subtype each, as Android keyboards make one per language and layout: the layout's language
 * tag, its description as the name, and {@code KeyboardLayoutSet=<xkb layout>} (plus
 * {@code AsciiCapable} for Latin layouts) as the extra value, as AOSP's LatinIME writes them.
 * The current subtype is the active layout. Without a display or keymap, the one subtype is a
 * keyboard for the system's first locale. When the layouts or the active one change after an
 * app has read them ({@link #layoutChanged}), {@code selected_input_method_subtype}'s observers
 * are notified and {@code ACTION_INPUT_METHOD_CHANGED} is broadcast in the app. The service is
 * not real: binding it fails ({@link Services}), as for an app lacking
 * {@code BIND_INPUT_METHOD}.
 */
public final class HostInputMethod {
    /** The input method's package. */
    public static final String PACKAGE = "droiduin.ime";
    /** Its {@code InputMethodService}. */
    public static final String SERVICE = PACKAGE + ".HostInputMethod";
    /** Its id, as {@code InputMethodInfo.getId()} and the settings name it. */
    public static final String ID = PACKAGE + "/.HostInputMethod";
    static final String LABEL = "Desktop keyboard";
    /**
     * What it requests, as a keyboard on Android does (AOSP LatinIME's, without its account,
     * contacts and storage ones, which only its sync and personal dictionary use).
     */
    static final String[] PERMISSIONS = {
        "android.permission.VIBRATE", "android.permission.READ_USER_DICTIONARY",
        "android.permission.WRITE_USER_DICTIONARY", "android.permission.RECEIVE_BOOT_COMPLETED",
    };
    /** The meta-data key of an input method's XML (AOSP {@code InputMethod.SERVICE_META_DATA}). */
    private static final String META_DATA = "android.view.im";
    /** AOSP {@code Settings.Secure.INPUT_METHODS_SUBTYPE_HISTORY} (hidden). */
    private static final String SUBTYPE_HISTORY = "input_methods_subtype_history";

    /** The subtypes and the current one's index, as last read; null: read again. */
    private record Subtypes(List<InputMethodSubtype> all, int current) {}

    private static volatile Subtypes sSubtypes;

    private HostInputMethod() {}

    /** The input method's info, with its subtypes. */
    public static InputMethodInfo info() {
        ResolveInfo ri = new ResolveInfo();
        ri.serviceInfo = serviceInfo();
        ri.nonLocalizedLabel = LABEL;
        return new InputMethodInfo(ri, null, subtypes());
    }

    /** Its subtypes, one per keyboard layout, all enabled. */
    public static List<InputMethodSubtype> subtypes() {
        return read().all();
    }

    /** Its current subtype: the active keyboard layout's. */
    public static InputMethodSubtype subtype() {
        Subtypes s = read();
        return s.all().get(s.current());
    }

    /**
     * The keyboard's layouts or active layout changed (the display's upcall, main thread):
     * when an app had read them and they differ now, notifies the observers of
     * {@code selected_input_method_subtype} and broadcasts {@code ACTION_INPUT_METHOD_CHANGED}.
     */
    public static void layoutChanged() {
        Subtypes old = sSubtypes;
        if (old == null) {
            return; // never read: nothing an app saw changed
        }
        sSubtypes = null;
        if (read().equals(old)) {
            return;
        }
        android.app.Application app = android.app.ActivityThread.currentApplication();
        if (app == null) {
            return;
        }
        app.getContentResolver().notifyChange(android.net.Uri.withAppendedPath(
                Settings.Secure.CONTENT_URI, Settings.Secure.SELECTED_INPUT_METHOD_SUBTYPE),
                null);
        Broadcasts.send(new Intent(Intent.ACTION_INPUT_METHOD_CHANGED)
                .putExtra("input_method_id", ID)
                .addFlags(Intent.FLAG_RECEIVER_REPLACE_PENDING));
    }

    private static Subtypes read() {
        Subtypes s = sSubtypes;
        if (s != null) {
            return s;
        }
        KeyboardLayouts.Snapshot layouts = KeyboardLayouts.read();
        List<InputMethodSubtype> all = new ArrayList<>(Math.max(1, layouts.layouts().size()));
        for (KeyboardLayouts.Layout l : layouts.layouts()) {
            all.add(subtype(l));
        }
        if (all.isEmpty()) {
            Locale locale = droiduin.settings.SystemSettings.systemLocales().get(0);
            all.add(new InputMethodSubtype.InputMethodSubtypeBuilder()
                    .setSubtypeLocale(locale.toString())
                    .setLanguageTag(locale.toLanguageTag())
                    .setSubtypeMode("keyboard")
                    .setIsAsciiCapable(true)
                    .build());
        }
        s = new Subtypes(List.copyOf(all),
                Math.clamp(layouts.active(), 0, all.size() - 1));
        sSubtypes = s;
        return s;
    }

    /** The keyboard subtype of layout {@code l}. */
    private static InputMethodSubtype subtype(KeyboardLayouts.Layout l) {
        List<String> extras = new ArrayList<>(2);
        if (!l.name().isEmpty()) {
            extras.add("KeyboardLayoutSet=" + l.name());
        }
        if (l.ascii()) {
            extras.add("AsciiCapable");
        }
        return new InputMethodSubtype.InputMethodSubtypeBuilder()
                .setSubtypeLocale(Locale.forLanguageTag(l.languageTag()).toString())
                .setLanguageTag(l.languageTag())
                .setSubtypeMode("keyboard")
                .setSubtypeNameOverride(l.description())
                .setSubtypeExtraValue(String.join(",", extras))
                .setIsAsciiCapable(l.ascii())
                .build();
    }

    /**
     * The {@code Settings.Secure} value of input method setting {@code name}, or null when
     * {@code name} is not one.
     */
    public static String secureSetting(String name) {
        switch (name) {
            case Settings.Secure.DEFAULT_INPUT_METHOD:
            case Settings.Secure.ENABLED_INPUT_METHODS:
                return ID;
            case Settings.Secure.SELECTED_INPUT_METHOD_SUBTYPE:
                return Integer.toString(subtype().hashCode());
            case SUBTYPE_HISTORY:
                return ID + ";" + subtype().hashCode();
            default:
                return null;
        }
    }

    /** The package's ApplicationInfo: a system package of the system uid. */
    static ApplicationInfo applicationInfo() {
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = app.processName = PACKAGE;
        app.nonLocalizedLabel = LABEL;
        app.uid = android.os.Process.SYSTEM_UID;
        app.enabled = true;
        app.minSdkVersion = app.targetSdkVersion = android.os.Build.VERSION.SDK_INT;
        app.primaryCpuAbi = System.getProperty("droiduin.host_abi", "x86_64");
        app.flags = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_INSTALLED;
        return app;
    }

    /** The service's info, with its meta-data (no XML resource: the system parses none). */
    static ServiceInfo serviceInfo() {
        ServiceInfo info = new ServiceInfo();
        info.applicationInfo = applicationInfo();
        info.packageName = PACKAGE;
        info.name = SERVICE;
        info.nonLocalizedLabel = LABEL;
        info.permission = android.Manifest.permission.BIND_INPUT_METHOD;
        info.exported = true;
        info.enabled = true;
        info.metaData = new android.os.Bundle();
        info.metaData.putInt(META_DATA, 0);
        return info;
    }

    /** A new copy of the service's filter. */
    private static IntentFilter filter() {
        return new IntentFilter(android.view.inputmethod.InputMethod.SERVICE_INTERFACE);
    }

    /** Whether {@code component} is the input method's service. */
    static boolean isService(ComponentName component) {
        return component != null && PACKAGE.equals(component.getPackageName())
                && SERVICE.equals(component.getClassName());
    }

    /**
     * The service as {@code queryIntentServices(intent)} finds it: one ResolveInfo when the
     * intent names it, or is for its package (or any) and its filter matches; else none.
     */
    static List<ResolveInfo> services(Intent intent) {
        List<ResolveInfo> out = new ArrayList<>(1);
        ComponentName component = intent.getComponent();
        IntentFilter f = filter();
        int match;
        if (component != null) {
            if (!isService(component)) {
                return out;
            }
            match = IntentFilter.MATCH_CATEGORY_EMPTY | IntentFilter.MATCH_ADJUSTMENT_NORMAL;
        } else {
            if (intent.getPackage() != null && !PACKAGE.equals(intent.getPackage())) {
                return out;
            }
            match = f.match(intent.getAction(), intent.getType(), intent.getScheme(),
                    intent.getData(), intent.getCategories(), "PackageManager");
            if (match < 0) {
                return out;
            }
        }
        ResolveInfo ri = new ResolveInfo();
        ri.serviceInfo = serviceInfo();
        ri.filter = f;
        ri.match = match;
        ri.nonLocalizedLabel = LABEL;
        out.add(ri);
        return out;
    }
}
