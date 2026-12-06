package droiduin.runtime;

import java.lang.reflect.Field;
import java.util.List;

/**
 * Android's {@code pm} as an app runs it ({@link ProcessLauncher}): a process in the app's VM
 * that answers the two read-only commands apps use, from the app's own
 * {@code PackageManager}, so it shows only the packages the app sees (package visibility),
 * at the paths the app is told:
 * <ul>
 * <li>{@code pm path PACKAGE}: {@code package:<sourceDir>}, then one such line per split;
 * nothing and exit 1 for a package the app can't see.
 * <li>{@code pm list packages [-f] [-3] [-s] [-e] [-d] [FILTER]}: one
 * {@code package:[<sourceDir>=]<name>} line per package ({@code -f} the path; {@code -3}
 * third-party only, {@code -s} system only, {@code -e} enabled only, {@code -d} disabled
 * only; FILTER a substring of the name), as AOSP's {@code PackageManagerShellCommand}
 * prints them; another option prints its {@code Error: Unknown option} line and exits 255.
 * </ul>
 * Every other command needs the shell's permissions on Android, which an app lacks: it
 * prints a {@code SecurityException} on stderr and exits 255.
 *
 * <p>Pure JDK. Without the framework (the translator tests) there are no packages.
 */
final class Pm {
    /** {@code ApplicationInfo.FLAG_SYSTEM}. */
    private static final int FLAG_SYSTEM = 1;

    private Pm() {}

    /** {@code pm} run with {@code args} (the words after the program). */
    static Process start(List<String> args) {
        String command = args.isEmpty() ? "" : args.get(0);
        List<String> rest = args.subList(Math.min(1, args.size()), args.size());
        if (command.equals("path")) {
            return path(rest);
        }
        if (command.equals("list") && !rest.isEmpty()
                && (rest.get(0).equals("packages") || rest.get(0).equals("package"))) {
            return listPackages(rest.subList(1, rest.size()));
        }
        return new FinishedProcess("", "Exception occurred while executing '" + command
                + "':\njava.lang.SecurityException: pm " + command
                + " needs the shell's permissions\n", 255);
    }

    private static Process path(List<String> args) {
        if (args.isEmpty()) {
            return new FinishedProcess("", "Error: no package specified\n", 1);
        }
        Package p = Package.of(packageInfo(args.get(0)));
        if (p == null) {
            return new FinishedProcess("", "", 1);
        }
        StringBuilder out = new StringBuilder();
        out.append("package:").append(p.sourceDir).append('\n');
        for (String split : p.splits) {
            out.append("package:").append(split).append('\n');
        }
        return new FinishedProcess(out.toString(), "", 0);
    }

    private static Process listPackages(List<String> args) {
        boolean paths = false, thirdParty = false, system = false, enabled = false,
                disabled = false;
        int i = 0;
        for (; i < args.size() && args.get(i).startsWith("-"); i++) {
            switch (args.get(i)) {
                case "-f" -> paths = true;
                case "-3" -> thirdParty = true;
                case "-s" -> system = true;
                case "-e" -> enabled = true;
                case "-d" -> disabled = true;
                default -> {
                    return new FinishedProcess("Error: Unknown option: " + args.get(i) + "\n",
                            "", 255);
                }
            }
        }
        String filter = i < args.size() ? args.get(i) : null;
        StringBuilder out = new StringBuilder();
        for (Object info : installedPackages()) {
            Package p = Package.of(info);
            if (p == null || (filter != null && !p.name.contains(filter))
                    || (thirdParty && p.system) || (system && !p.system)
                    || (enabled && !p.enabled) || (disabled && p.enabled)) {
                continue;
            }
            out.append("package:");
            if (paths) {
                out.append(p.sourceDir).append('=');
            }
            out.append(p.name).append('\n');
        }
        return new FinishedProcess(out.toString(), "", 0);
    }

    /** What {@code pm} prints of a {@code PackageInfo}. */
    private record Package(String name, String sourceDir, String[] splits, boolean system,
            boolean enabled) {
        /** {@code info}'s fields; null for null (or no framework). */
        static Package of(Object info) {
            if (info == null) {
                return null;
            }
            try {
                Class<?> pi = Class.forName("android.content.pm.PackageInfo");
                Object app = pi.getField("applicationInfo").get(info);
                if (app == null) {
                    return null;
                }
                Class<?> ai = Class.forName("android.content.pm.ApplicationInfo");
                Field splits = ai.getField("splitSourceDirs");
                String[] s = (String[]) splits.get(app);
                return new Package((String) pi.getField("packageName").get(info),
                        (String) ai.getField("sourceDir").get(app), s != null ? s : new String[0],
                        (ai.getField("flags").getInt(app) & FLAG_SYSTEM) != 0,
                        ai.getField("enabled").getBoolean(app));
            } catch (ReflectiveOperationException | LinkageError e) {
                return null;
            }
        }
    }

    /** The app's {@code PackageManager}; null without the framework or an application. */
    private static Object packageManager() throws ReflectiveOperationException {
        Object app = Class.forName("android.app.ActivityThread")
                .getMethod("currentApplication").invoke(null);
        return app == null ? null
                : Class.forName("android.content.Context").getMethod("getPackageManager")
                        .invoke(app);
    }

    /** The {@code PackageInfo} of {@code name} if the app sees it, else null. */
    private static Object packageInfo(String name) {
        try {
            Object pm = packageManager();
            return pm == null ? null : Class.forName("android.content.pm.PackageManager")
                    .getMethod("getPackageInfo", String.class, int.class).invoke(pm, name, 0);
        } catch (ReflectiveOperationException | LinkageError e) {
            return null; // NameNotFoundException too: a package the app can't see
        }
    }

    /** The {@code PackageInfo}s of every package the app sees; none without the framework. */
    private static List<?> installedPackages() {
        try {
            Object pm = packageManager();
            Object list = pm == null ? null : Class.forName("android.content.pm.PackageManager")
                    .getMethod("getInstalledPackages", int.class).invoke(pm, 0);
            return list != null ? (List<?>) list : List.of();
        } catch (ReflectiveOperationException | LinkageError e) {
            return List.of();
        }
    }
}
