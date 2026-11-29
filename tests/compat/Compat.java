import java.awt.image.BufferedImage;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import javax.imageio.ImageIO;

/**
 * Helpers for tests/compat/survey.sh, run as a single-file program ({@code java Compat.java}).
 *
 * <ul>
 * <li>{@code scan <framework.jar> <app.jar>}: reads every field access and invoke in the
 * app's translated classes, resolves each to its declaring class (app, framework.jar or the
 * host JDK) and prints one TSV line per problem member with its call-site count:
 * {@code notimpl} (the framework body throws {@code droiduin.NotImplemented} at once),
 * {@code notimpl-partial} (it throws it on some path), {@code missing-fw} (an Android class
 * or member framework.jar lacks) and {@code missing-java} (a {@code java.*}-style class or
 * member the host JDK lacks: Android-only API).
 * <li>{@code behaviors <framework.jar> <app dir>...}: platform behaviors apps rely on beyond
 * Java API members ({@link #PROBES}: dynamic code loading, splits and feature delivery, assets
 * and files inside the APK, Android paths, process starts and commands, system properties,
 * hidden classes and members reached by reflection, manifest attributes and APK entries).
 * Each app dir holds the app's translated {@code classes.jar} and its APKs ({@code *.apk},
 * base and splits): an installed app's {@code <prefix>/data/app/<pkg>} as it is, or an APK
 * linked as {@code base.apk} beside {@code droiduin translate --classpath <framework.jar>
 * <apk> classes.jar}. Prints one TSV line per probe and match: area, probe, detail, number of
 * apps, the apps (dir names). A large corpus runs in shards (about 2 min for Instagram's
 * 66 MB jar); merge them by joining the app lists of equal area/probe/detail.
 * <li>{@code blank <png>}: prints how much structure the picture has: its edge pixels (a
 * neighbor below or to the right differs by more than 48 in summed RGB) in units of the
 * picture's width. A blank window scores 0; real screens score from about 3 (an empty note:
 * three menu icons and a hint) up, however much of them is one background. With
 * {@code <x> <y> <w> <h>}, only that rect counts (in units of its width).
 * <li>{@code color <png> <rrggbb> <x> <y> <w> <h>}: prints how many pixels of that rect are
 * that color (within 24 in summed RGB).
 * </ul>
 */
public final class Compat {
    public static void main(String[] args) throws Exception {
        if (args.length == 3 && args[0].equals("scan")) {
            scan(new File(args[1]), new File(args[2]));
        } else if (args.length >= 3 && args[0].equals("behaviors")) {
            List<File> dirs = new ArrayList<>();
            for (int i = 2; i < args.length; i++) dirs.add(new File(args[i]));
            behaviors(new File(args[1]), dirs);
        } else if (args.length == 2 && args[0].equals("blank")) {
            BufferedImage img = ImageIO.read(new File(args[1]));
            blank(img, 0, 0, img.getWidth(), img.getHeight());
        } else if (args.length == 6 && args[0].equals("blank")) {
            blank(ImageIO.read(new File(args[1])), Integer.parseInt(args[2]),
                    Integer.parseInt(args[3]), Integer.parseInt(args[4]), Integer.parseInt(args[5]));
        } else if (args.length == 7 && args[0].equals("color")) {
            int rgb = Integer.parseInt(args[2], 16);
            int x0 = Integer.parseInt(args[3]), y0 = Integer.parseInt(args[4]);
            int w = Integer.parseInt(args[5]), h = Integer.parseInt(args[6]);
            int[] px = ImageIO.read(new File(args[1])).getRGB(x0, y0, w, h, null, 0, w);
            int n = 0;
            for (int p : px) {
                if (rgbDistance(p, rgb) <= 24) {
                    n++;
                }
            }
            System.out.println(n);
        } else {
            throw new IllegalArgumentException("usage: Compat scan <framework.jar> <app.jar>"
                    + " | behaviors <framework.jar> <app dir>..."
                    + " | blank <png> [<x> <y> <w> <h>] | color <png> <rrggbb> <x> <y> <w> <h>");
        }
    }

    static void blank(BufferedImage img, int x0, int y0, int w, int h) {
        int[] px = img.getRGB(x0, y0, w, h, null, 0, w);
        long edges = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x];
                if (x + 1 < w && rgbDistance(p, px[y * w + x + 1]) > 48) {
                    edges++;
                }
                if (y + 1 < h && rgbDistance(p, px[(y + 1) * w + x]) > 48) {
                    edges++;
                }
            }
        }
        System.out.printf("%.2f%n", (double) edges / w);
    }

    private static int rgbDistance(int a, int b) {
        return Math.abs(((a >> 16) & 255) - ((b >> 16) & 255))
                + Math.abs(((a >> 8) & 255) - ((b >> 8) & 255)) + Math.abs((a & 255) - (b & 255));
    }

    // ---- class files ----

    /** A member reference at a call site: owner/name/descriptor; field when desc lacks '('. */
    record Ref(String owner, String name, String desc) {}

    static final class Cls {
        String name, superName;
        String[] interfaces;
        /** name+desc of declared methods and fields -> offset of the first NotImplemented
         * reference in the body (-1 none); fields map to -1. */
        final Map<String, Integer> members = new HashMap<>();
        final List<Ref> refs = new ArrayList<>();
        /** The class's string constants (only when refs are kept). */
        final List<String> strings = new ArrayList<>();
    }

    private static final String NOT_IMPLEMENTED = "droiduin/NotImplemented";

    static Cls parse(InputStream in, boolean keepRefs) throws IOException {
        DataInputStream d = new DataInputStream(in);
        if (d.readInt() != 0xCAFEBABE) {
            throw new IOException("not a class file");
        }
        d.readInt();
        int n = d.readUnsignedShort();
        Object[] cp = new Object[n];
        int[][] links = new int[n][];
        for (int i = 1; i < n; i++) {
            int tag = d.readUnsignedByte();
            switch (tag) {
                case 1 -> cp[i] = d.readUTF();
                case 3, 4 -> d.readInt();
                case 5, 6 -> { d.readLong(); i++; }
                case 7, 8, 16, 19, 20 -> links[i] = new int[] {tag, d.readUnsignedShort()};
                case 9, 10, 11, 12, 17, 18 ->
                        links[i] = new int[] {tag, d.readUnsignedShort(), d.readUnsignedShort()};
                case 15 -> { d.readUnsignedByte(); d.readUnsignedShort(); }
                default -> throw new IOException("bad constant tag " + tag);
            }
        }
        Cls c = new Cls();
        if (keepRefs) {
            for (int i = 1; i < n; i++) {
                if (links[i] != null && links[i][0] == 8) {
                    c.strings.add((String) cp[links[i][1]]);
                }
            }
        }
        d.readUnsignedShort();
        c.name = className(cp, links, d.readUnsignedShort());
        int sup = d.readUnsignedShort();
        c.superName = sup == 0 ? null : className(cp, links, sup);
        c.interfaces = new String[d.readUnsignedShort()];
        for (int i = 0; i < c.interfaces.length; i++) {
            c.interfaces[i] = className(cp, links, d.readUnsignedShort());
        }
        for (int kind = 0; kind < 2; kind++) {
            int count = d.readUnsignedShort();
            for (int i = 0; i < count; i++) {
                d.readUnsignedShort();
                String key = cp[d.readUnsignedShort()] + "" + cp[d.readUnsignedShort()];
                int notImpl = -1;
                int attrs = d.readUnsignedShort();
                for (int a = 0; a < attrs; a++) {
                    String attr = (String) cp[d.readUnsignedShort()];
                    byte[] body = new byte[d.readInt()];
                    d.readFully(body);
                    if (kind == 1 && attr.equals("Code")) {
                        notImpl = code(body, cp, links, keepRefs ? c.refs : null);
                    }
                }
                c.members.put(key, notImpl);
            }
        }
        return c;
    }

    private static String className(Object[] cp, int[][] links, int i) {
        return (String) cp[links[i][1]];
    }

    /**
     * Walks a Code attribute's instructions; adds member references to {@code refs} (when
     * not null) and returns the offset of the first NotImplemented reference, or -1.
     */
    private static int code(byte[] attr, Object[] cp, int[][] links, List<Ref> refs) {
        int len = u4(attr, 4);
        int start = 8, end = start + len, notImpl = -1;
        for (int pc = start; pc < end; ) {
            int op = attr[pc] & 0xff;
            int idx = pc + 2 < attr.length ? u2(attr, pc + 1) : 0;
            if (op >= 0xb2 && op <= 0xb9) {
                int[] ref = links[idx];
                int[] nat = links[ref[2]];
                String owner = className(cp, links, ref[1]);
                if (owner.equals(NOT_IMPLEMENTED) && notImpl < 0) {
                    notImpl = pc - start;
                }
                if (refs != null) {
                    refs.add(new Ref(owner, (String) cp[nat[1]], (String) cp[nat[2]]));
                }
            } else if (op == 0xbb && notImpl < 0
                    && className(cp, links, idx).equals(NOT_IMPLEMENTED)) {
                notImpl = pc - start;
            }
            pc += insnLength(attr, pc, start);
        }
        return notImpl;
    }

    private static int insnLength(byte[] b, int pc, int start) {
        int op = b[pc] & 0xff;
        switch (op) {
            case 0x10, 0x12, 0xa9, 0xbc: return 2;
            case 0x11, 0x13, 0x14, 0x84, 0xbb, 0xbd, 0xc0, 0xc1, 0xc6, 0xc7: return 3;
            case 0xb9, 0xba, 0xc8, 0xc9: return 5;
            case 0xc5: return 4;
            case 0xc4: return (b[pc + 1] & 0xff) == 0x84 ? 6 : 4;
            case 0xaa, 0xab: {
                int p = pc + 1;
                p += (4 - (p - start) % 4) % 4;
                if (op == 0xaa) {
                    int low = u4(b, p + 4), high = u4(b, p + 8);
                    return p + 12 + (high - low + 1) * 4 - pc;
                }
                return p + 8 + u4(b, p + 4) * 8 - pc;
            }
            default:
                if ((op >= 0x15 && op <= 0x19) || (op >= 0x36 && op <= 0x3a)) return 2;
                if ((op >= 0x99 && op <= 0xa8) || (op >= 0xb2 && op <= 0xb8)) return 3;
                return 1;
        }
    }

    private static int u2(byte[] b, int i) {
        return (b[i] & 0xff) << 8 | (b[i + 1] & 0xff);
    }

    private static int u4(byte[] b, int i) {
        return u2(b, i) << 16 | u2(b, i + 2);
    }

    static Map<String, Cls> readJar(File jar, boolean keepRefs) throws IOException {
        Map<String, Cls> out = new HashMap<>();
        try (JarFile j = new JarFile(jar)) {
            for (JarEntry e : java.util.Collections.list(j.entries())) {
                if (e.getName().endsWith(".class") && !e.getName().startsWith("META-INF/")) {
                    try (InputStream in = j.getInputStream(e)) {
                        Cls c = parse(in, keepRefs);
                        out.put(c.name, c);
                    }
                }
            }
        }
        return out;
    }

    // ---- resolution ----

    /** Packages that belong to the platform: a miss here is a gap, not an optional library. */
    private static final String[] PLATFORM = {"android/", "java/", "javax/", "dalvik/",
            "org/json/", "org/xmlpull/", "org/w3c/", "org/xml/", "org/apache/http/",
            "com/android/", "sun/misc/", "libcore/"};

    static Map<String, Cls> app, framework;
    static final Map<String, Object> hostClasses = new HashMap<>();

    /** The host JDK class, or null when the host lacks it. */
    static Class<?> host(String name) {
        Object c = hostClasses.computeIfAbsent(name, n -> {
            try {
                return Class.forName(n.replace('/', '.'), false,
                        ClassLoader.getPlatformClassLoader());
            } catch (ClassNotFoundException | LinkageError e) {
                return Boolean.FALSE;
            }
        });
        return c instanceof Class<?> k ? k : null;
    }

    /** Where a reference lands. */
    record Hit(String where, String owner, int notImpl) {}

    static final Hit UNRESOLVED = new Hit("unresolved", null, -1);

    /** Finds the class declaring {@code key} from {@code owner} up (supers, then interfaces). */
    static Hit resolve(String owner, String key, boolean field, HashSet<String> seen) {
        if (!seen.add(owner)) {
            return null;
        }
        // The app loader is parent-first: framework.jar wins over an app's own copy of a
        // platform class (some APKs carry stubs of newer android.* classes).
        Cls c = framework.get(owner);
        String where = "fw";
        if (c == null) {
            c = app.get(owner);
            where = "app";
        }
        if (c == null) {
            if (owner.startsWith("android/") || owner.startsWith("dalvik/")
                    || owner.startsWith("com/android/")) {
                return new Hit("missing-fw-class", owner, -1);
            }
            Class<?> k = host(owner);
            if (k == null) {
                return isPlatform(owner) ? new Hit("missing-java-class", owner, -1) : UNRESOLVED;
            }
            return hostHas(k, key, field) ? new Hit("jdk", owner, -1) : null;
        }
        Integer ni = c.members.get(key);
        if (ni != null) {
            return new Hit(where, owner, ni);
        }
        Hit missingClass = null;
        List<String> next = new ArrayList<>();
        if (c.superName != null) next.add(c.superName);
        next.addAll(List.of(c.interfaces));
        for (String s : next) {
            Hit h = resolve(s, key, field, seen);
            if (h == null) continue;
            if (h.where.startsWith("missing") || h == UNRESOLVED) {
                if (missingClass == null) missingClass = h;
                continue;
            }
            return h;
        }
        return missingClass;
    }

    static boolean isPlatform(String name) {
        for (String p : PLATFORM) {
            if (name.startsWith(p)) return true;
        }
        return false;
    }

    /** Whether host class {@code k} or its supertypes declare {@code key}. */
    static boolean hostHas(Class<?> k, String key, boolean field) {
        ArrayDeque<Class<?>> todo = new ArrayDeque<>(List.of(k));
        HashSet<Class<?>> seen = new HashSet<>();
        while (!todo.isEmpty()) {
            Class<?> c = todo.poll();
            if (!seen.add(c)) continue;
            try {
                if (field) {
                    for (Field f : c.getDeclaredFields()) {
                        if (key.equals(f.getName() + f.getType().descriptorString())) return true;
                    }
                } else {
                    for (Method m : c.getDeclaredMethods()) {
                        if (key.equals(m.getName() + MethodType.methodType(m.getReturnType(),
                                m.getParameterTypes()).toMethodDescriptorString())) return true;
                    }
                    for (Constructor<?> m : c.getDeclaredConstructors()) {
                        if (key.equals("<init>" + MethodType.methodType(void.class,
                                m.getParameterTypes()).toMethodDescriptorString())) return true;
                    }
                }
            } catch (LinkageError e) {
                return true; // can't introspect; don't report
            }
            if (c.getSuperclass() != null) todo.add(c.getSuperclass());
            todo.addAll(List.of(c.getInterfaces()));
        }
        return false;
    }

    static void scan(File frameworkJar, File appJar) throws IOException {
        framework = readJar(frameworkJar, false);
        app = readJar(appJar, true);
        Map<String, Integer> counts = new TreeMap<>();
        for (Cls c : app.values()) {
            for (Ref r : c.refs) {
                boolean field = !r.desc.startsWith("(");
                // Signature-polymorphic: any descriptor is valid.
                if (r.owner.equals("java/lang/invoke/MethodHandle")
                        || r.owner.equals("java/lang/invoke/VarHandle")) continue;
                Hit h = resolve(r.owner, r.name + r.desc, field, new HashSet<>());
                String kind;
                String member;
                if (h == null) {
                    // Searched up to platform classes and nobody declares it.
                    String base = platformAncestor(r.owner);
                    if (base == null || (base.equals("java/lang/Object") && !r.owner.equals(base))) continue;
                    kind = framework.containsKey(base) || base.startsWith("android/")
                            ? "missing-fw" : "missing-java";
                    member = pretty(base, r.name, r.desc);
                } else if (h.where.equals("missing-fw-class")) {
                    kind = "missing-fw";
                    member = h.owner.replace('/', '.');
                } else if (h.where.equals("missing-java-class")) {
                    kind = "missing-java";
                    member = h.owner.replace('/', '.');
                } else if (h.where.equals("fw") && h.notImpl >= 0) {
                    // ponytail: "partial" = first NotImplemented reference past the first few
                    // instructions; generated stubs throw at offset 0-4.
                    kind = h.notImpl <= 8 ? "notimpl" : "notimpl-partial";
                    member = pretty(h.owner, r.name, r.desc);
                } else {
                    continue;
                }
                counts.merge(kind + "\t" + member, 1, Integer::sum);
            }
        }
        counts.forEach((k, v) -> System.out.println(k + "\t" + v));
    }

    /** The first framework or platform class in {@code owner}'s superclass chain, else null. */
    static String platformAncestor(String owner) {
        for (String c = owner; c != null; ) {
            if (framework.containsKey(c) || isPlatform(c)) return c;
            Cls k = app.get(c);
            c = k == null ? null : k.superName;
        }
        return null;
    }

    /** {@code pkg.Cls#name(param.Types)}, the form NotImplemented messages use. */
    static String pretty(String owner, String name, String desc) {
        StringBuilder sb = new StringBuilder(owner.replace('/', '.')).append('#').append(name);
        if (!desc.startsWith("(")) return sb.toString();
        sb.append('(');
        int i = 1;
        boolean first = true;
        while (desc.charAt(i) != ')') {
            int dims = 0;
            while (desc.charAt(i) == '[') { dims++; i++; }
            String t;
            char ch = desc.charAt(i);
            if (ch == 'L') {
                int semi = desc.indexOf(';', i);
                t = desc.substring(i + 1, semi).replace('/', '.');
                i = semi + 1;
            } else {
                t = switch (ch) {
                    case 'Z' -> "boolean"; case 'B' -> "byte"; case 'C' -> "char";
                    case 'S' -> "short"; case 'I' -> "int"; case 'J' -> "long";
                    case 'F' -> "float"; default -> "double";
                };
                i++;
            }
            if (!first) sb.append(',');
            first = false;
            sb.append(t).append("[]".repeat(dims));
        }
        return sb.append(')').toString();
    }

    // ---- behaviors ----

    /**
     * A platform behavior an app may rely on. {@code kind}: {@code M} a member reference
     * ({@code owner|owner#name}, name {@code *} = any member, reported by name; the owner
     * matches at the call site or where the member resolves), {@code X} a class extending or
     * implementing {@code owner|owner}, {@code S} a string constant equal to one of
     * {@code a|b}, {@code R} a string constant matching the regex (each match reported).
     */
    record Probe(String area, String name, char kind, String pattern) {}

    static final Probe[] PROBES = {
        // Dynamic code loading.
        new Probe("dyncode", "DexClassLoader", 'M', "dalvik/system/DexClassLoader#<init>"),
        new Probe("dyncode", "PathClassLoader", 'M', "dalvik/system/PathClassLoader#<init>"),
        new Probe("dyncode", "InMemoryDexClassLoader", 'M',
                "dalvik/system/InMemoryDexClassLoader#<init>"),
        new Probe("dyncode", "DelegateLastClassLoader", 'M',
                "dalvik/system/DelegateLastClassLoader#<init>"),
        new Probe("dyncode", "BaseDexClassLoader", 'M', "dalvik/system/BaseDexClassLoader#*"),
        new Probe("dyncode", "extends dex loader", 'X', "dalvik/system/BaseDexClassLoader"
                + "|dalvik/system/DexClassLoader|dalvik/system/PathClassLoader"
                + "|dalvik/system/InMemoryDexClassLoader|dalvik/system/DelegateLastClassLoader"),
        new Probe("dyncode", "DexFile", 'M', "dalvik/system/DexFile#*"),
        new Probe("dyncode", "createPackageContext", 'M',
                "android/content/Context|android/content/ContextWrapper#createPackageContext"),
        new Probe("dyncode", "ClassLoader resources", 'M', "java/lang/ClassLoader#getResource"
                + "|getResourceAsStream|getResources"),
        new Probe("dyncode", "loader internals (reflection)", 'S', "pathList|dexElements"
                + "|nativeLibraryDirectories|nativeLibraryPathElements|makePathElements"
                + "|makeDexElements|makeInMemoryDexElements|systemNativeLibraryDirectories"),
        new Probe("dyncode", "secondary dex names", 'R', "classes[0-9]*\\.dex"),
        new Probe("dyncode", "MultiDex.install", 'M', "androidx/multidex/MultiDex#install"
                + "|android/support/multidex/MultiDex#install"),
        // Splits and delivery.
        new Probe("splits", "createContextForSplit", 'M',
                "android/content/Context|android/content/ContextWrapper#createContextForSplit"),
        new Probe("splits", "ApplicationInfo field", 'M', "android/content/pm/ApplicationInfo#"
                + "sourceDir|publicSourceDir|splitSourceDirs|splitPublicSourceDirs|splitNames"
                + "|nativeLibraryDir|sharedLibraryFiles|splitClassLoaderNames|dataDir"
                + "|deviceProtectedDataDir|credentialProtectedDataDir|processName|className"),
        new Probe("splits", "PackageInfo.splitNames", 'M',
                "android/content/pm/PackageInfo#splitNames|splitRevisionCodes"),
        new Probe("splits", "hidden ApplicationInfo field (reflection)", 'S',
                "nativeLibraryRootDir|primaryCpuAbi|secondaryCpuAbi|secondaryNativeLibraryDir"
                + "|nativeLibraryRootRequiresIsa|resourceDirs|scanSourceDir|seInfo"),
        new Probe("splits", "SplitCompat / feature delivery", 'S', "splitcompat"
                + "|com.google.android.play.core.splitinstall.SplitInstallManager"
                + "|com.android.dynamic.apk.fused.modules|com.android.vending.splits"
                + "|com.android.vending.splits.required"),
        new Probe("splits", "Context dir", 'M', "android/content/Context"
                + "|android/content/ContextWrapper#getObbDir|getObbDirs|getExternalFilesDir"
                + "|getExternalFilesDirs|getExternalCacheDir|getExternalCacheDirs"
                + "|getExternalMediaDirs|getNoBackupFilesDir|getCodeCacheDir|getDataDir"
                + "|getPackageCodePath|getPackageResourcePath|getDir|getDatabasePath"),
        new Probe("splits", "Environment", 'M', "android/os/Environment#*"),
        // Assets and files inside the APK.
        new Probe("assets", "AssetManager", 'M', "android/content/res/AssetManager#openFd"
                + "|openNonAssetFd|openNonAsset|openXmlResourceParser|openXmlBlockAsset|list"
                + "|addAssetPath|addAssetPaths|setApkAssets|getApkAssets"),
        new Probe("assets", "AssetFileDescriptor", 'M', "android/content/res/AssetFileDescriptor#"
                + "getStartOffset|getFileDescriptor|getParcelFileDescriptor|getLength"
                + "|getDeclaredLength|createInputStream"),
        new Probe("assets", "Resources fd", 'M', "android/content/res/Resources#openRawResourceFd"),
        new Probe("assets", "other packages' resources", 'M',
                "android/content/pm/PackageManager#getResourcesForApplication"),
        new Probe("assets", "AssetManager internals (reflection)", 'S', "addAssetPath"
                + "|addAssetPaths|addOverlayPath|mStringBlocks|ensureStringBlocks|setApkAssets"),
        // Paths apps assume.
        new Probe("paths", "/proc", 'R', "/proc/.*"),
        new Probe("paths", "/system", 'R', "/system/.*"),
        new Probe("paths", "other device path", 'R',
                "/(sys|dev|vendor|odm|product|apex|data/local|data/data|data/app|sdcard"
                + "|storage|mnt|cache|acct|config)(/.*)?"),
        // Processes and runtime.
        // The translator turns Runtime.exec and ProcessBuilder.start into ProcessLauncher calls.
        new Probe("process", "Runtime.exec", 'M',
                "java/lang/Runtime|droiduin/runtime/ProcessLauncher#exec"),
        new Probe("process", "ProcessBuilder", 'M',
                "java/lang/ProcessBuilder|droiduin/runtime/ProcessLauncher#<init>|command"
                + "|start"),
        new Probe("process", "command string", 'R', "(su|sh|getprop|setprop|logcat|pm|am"
                + "|dumpsys|cmd|wm|toybox|busybox|getenforce|pidof|screencap|uname|which|mount"
                + "|chmod|ping|ifconfig|netstat|ps|df|top|id|ls|cat|settings|service)"
                + "( [-/].*)?|(getprop|setprop|logcat|dumpsys|cmd|settings|su|which|pidof"
                + "|ping) [a-z][A-Za-z0-9_.:-]*( .*)?|am (start|broadcast|force-stop"
                + "|startservice|kill|stack|instrument).*|pm (list|path|install|clear|grant"
                + "|disable|enable|dump|uninstall).*|/system/x?bin/.*"),
        new Probe("process", "SystemProperties", 'M', "android/os/SystemProperties#*"),
        new Probe("process", "property key", 'R', "(?!dalvik\\.system\\.)"
                + "(ro|persist|sys|debug|gsm|dalvik|vold|init"
                + "|service|vendor|wifi|log|qemu|net\\.(dns|hostname))\\.[A-Za-z0-9_.\\-]+"),
        new Probe("process", "ActivityManager", 'M', "android/app/ActivityManager"
                + "#getMemoryClass|getLargeMemoryClass|isLowRamDevice|getMemoryInfo"
                + "|getRunningAppProcesses|getProcessMemoryInfo|getRunningServices"
                + "|getMyMemoryState|isRunningInTestHarness|isUserAMonkey|getAppTasks"
                + "|killBackgroundProcesses|getHistoricalProcessExitReasons"),
        new Probe("process", "Process", 'M', "android/os/Process#*"),
        new Probe("process", "Build field", 'M', "android/os/Build|android/os/Build$VERSION#*"),
        new Probe("process", "hidden class (reflection)", 'S', "android.os.SystemProperties"
                + "|dalvik.system.VMRuntime|android.app.ActivityThread|android.app.LoadedApk"
                + "|android.app.ContextImpl|android.app.AppGlobals|android.os.ServiceManager"
                + "|android.app.ActivityManagerNative|android.util.Singleton"
                + "|android.view.WindowManagerGlobal|android.app.ActivityThread$H"
                + "|android.app.ActivityThread$ActivityClientRecord|android.app.IActivityManager"
                + "|android.content.pm.IPackageManager|sun.misc.Unsafe|libcore.io.Libcore"
                + "|libcore.io.Os|dalvik.system.VMDebug|dalvik.system.VMStack"
                + "|dalvik.system.CloseGuard|android.os.Debug$MemoryInfo|java.lang.Daemons"
                + "|android.app.ApplicationLoaders|android.webkit.WebViewFactory"
                + "|android.graphics.HardwareRenderer|android.view.ThreadedRenderer"
                + "|android.os.StrictMode$ViolationInfo|android.app.QueuedWork"),
        new Probe("process", "hidden member (reflection)", 'S', "currentActivityThread"
                + "|currentApplication|currentPackageName|currentProcessName|sCurrentActivityThread"
                + "|mLoadedApk|mPackageInfo|mBoundApplication|mInitialApplication|mActivities"
                + "|mApplication|getInitialApplication|theUnsafe|THE_ONE|getUnsafe"
                + "|setHiddenApiExemptions|getRuntime|vmInstructionSet|is64Bit"
                + "|getCurrentInstructionSet"
                + "|mInstrumentation|mH|mCallback|mServices|mProviderMap|mResourcesManager"
                + "|mClassLoader|mBase|mResources|mAssets|gDefault|IActivityManagerSingleton"
                + "|sPackageManager|getPackageManager|mPM|sProviderInstance"),
        new Probe("process", "com.android.internal class", 'R', "com\\.android\\.internal\\..*"),
    };

    /** A probe hit of one app: which probe, and what matched. */
    record Match(Probe probe, String detail) {}

    /**
     * {@code behaviors <framework.jar> <app dir>...}: each app dir holds the app's translated
     * {@code classes.jar} and its APKs ({@code *.apk}: base and splits). Prints one TSV line
     * per probe and detail: area, probe, detail, number of apps, the apps (dir names).
     */
    static void behaviors(File frameworkJar, List<File> dirs) throws IOException {
        framework = readJar(frameworkJar, false);
        // Member probes by member name, for a quick test at each reference.
        Map<String, List<Probe>> byName = new HashMap<>();
        Map<Probe, String[]> owners = new HashMap<>();
        for (Probe p : PROBES) {
            if (p.kind == 'M') {
                String[] parts = p.pattern.split("#", 2);
                owners.put(p, parts[0].split("\\|"));
                for (String n : parts[1].split("\\|")) {
                    byName.computeIfAbsent(n, k -> new ArrayList<>()).add(p);
                }
            }
        }
        Map<Probe, java.util.regex.Pattern> regexes = new HashMap<>();
        Map<String, List<Probe>> exact = new HashMap<>();
        for (Probe p : PROBES) {
            if (p.kind == 'R') regexes.put(p, java.util.regex.Pattern.compile(p.pattern));
            if (p.kind == 'S') {
                for (String s : p.pattern.split("\\|")) {
                    exact.computeIfAbsent(s, k -> new ArrayList<>()).add(p);
                }
            }
        }
        Map<String, java.util.TreeSet<String>> found = new TreeMap<>();
        for (File dir : dirs) {
            String appName = dir.getName();
            HashSet<Match> hits = new HashSet<>();
            File jar = new File(dir, "classes.jar");
            app = jar.isFile() ? readJar(jar, true) : new HashMap<>();
            for (Cls c : app.values()) {
                for (Probe p : PROBES) {
                    if (p.kind != 'X') continue;
                    for (String o : p.pattern.split("\\|")) {
                        if (o.equals(c.superName) || List.of(c.interfaces).contains(o)) {
                            hits.add(new Match(p, o.substring(o.lastIndexOf('/') + 1)));
                        }
                    }
                }
                for (Ref r : c.refs) {
                    // "*" probes match the call-site owner only: resolving every reference
                    // would be slow, and static members are referenced through their owner.
                    for (Probe p : byName.getOrDefault("*", List.of())) {
                        if (List.of(owners.get(p)).contains(r.owner)) {
                            hits.add(new Match(p, r.name));
                        }
                    }
                    String declared = null;
                    for (Probe p : byName.getOrDefault(r.name, List.of())) {
                        List<String> os = List.of(owners.get(p));
                        boolean match = os.contains(r.owner);
                        // Constructors are not inherited: the call-site owner is the class.
                        if (!match && !r.name.equals("<init>")) {
                            if (declared == null) {
                                Hit h = resolve(r.owner, r.name + r.desc, !r.desc.startsWith("("),
                                        new HashSet<>());
                                declared = h != null && h.owner() != null ? h.owner() : "";
                            }
                            match = os.contains(declared);
                        }
                        if (match) hits.add(new Match(p, p.pattern.indexOf('|',
                                p.pattern.indexOf('#')) > 0 ? r.name : ""));
                    }
                }
                for (String s : c.strings) {
                    for (Probe p : exact.getOrDefault(s, List.of())) {
                        hits.add(new Match(p, s));
                    }
                    if (s.length() > 200) continue;
                    for (Map.Entry<Probe, java.util.regex.Pattern> e : regexes.entrySet()) {
                        if (e.getValue().matcher(s).matches()) hits.add(new Match(e.getKey(), s));
                    }
                }
            }
            app = null;
            File[] apks = dir.listFiles((d, n) -> n.endsWith(".apk"));
            if (apks != null) {
                java.util.Arrays.sort(apks);
                for (File apk : apks) {
                    manifestHits(apk, hits);
                }
            }
            for (Match h : hits) {
                found.computeIfAbsent(h.probe.area + "\t" + h.probe.name + "\t" + h.detail,
                        k -> new java.util.TreeSet<>()).add(appName);
            }
            System.err.println("behaviors: " + appName + ": " + hits.size() + " hits");
        }
        found.forEach((k, v) -> System.out.println(k + "\t" + v.size() + "\t"
                + String.join(",", v)));
    }

    static final Probe MANIFEST = new Probe("manifest", "attribute", 'A', "");
    static final Probe APK = new Probe("apk", "entry", 'A', "");

    /** Manifest attributes and APK entries that need platform support. */
    static void manifestHits(File apk, HashSet<Match> hits) throws IOException {
        boolean split = !apk.getName().equals("base.apk");
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(apk)) {
            boolean code = false, storedLib = false, storedAsset = false, assets = false;
            for (java.util.zip.ZipEntry e : java.util.Collections.list(z.entries())) {
                String n = e.getName();
                if (n.matches("classes[0-9]*\\.dex")) code = true;
                if (n.startsWith("lib/") && n.endsWith(".so")) {
                    if (e.getMethod() == java.util.zip.ZipEntry.STORED) storedLib = true;
                }
                if (n.startsWith("assets/")) {
                    assets = true;
                    if (e.getMethod() == java.util.zip.ZipEntry.STORED && e.getSize() > 0) {
                        storedAsset = true;
                    }
                }
            }
            if (split && code) hits.add(new Match(APK, "split with dex"));
            if (split && assets) hits.add(new Match(APK, "split with assets"));
            if (storedLib) hits.add(new Match(APK, "stored native library"));
            if (storedAsset) hits.add(new Match(APK, "stored asset (openFd-able)"));
            java.util.zip.ZipEntry m = z.getEntry("AndroidManifest.xml");
            if (m == null) return;
            byte[] xml;
            try (InputStream in = z.getInputStream(m)) {
                xml = in.readAllBytes();
            }
            for (String[] a : axmlAttributes(xml)) {
                String el = a[0], at = a[1], v = a[2];
                String d = switch (at) {
                    case "extractNativeLibs" ->
                            v.equals("false") ? "extractNativeLibs=false" : null;
                    case "isolatedSplits" -> v.equals("true") ? "isolatedSplits=true" : null;
                    case "isolatedProcess" -> v.equals("true") ? el + " isolatedProcess" : null;
                    case "useAppZygote" -> v.equals("true") ? "useAppZygote" : null;
                    case "zygotePreloadName" -> "zygotePreloadName";
                    case "useEmbeddedDex" -> v.equals("true") ? "useEmbeddedDex" : null;
                    case "process" -> el + " process " + (v.startsWith(":") ? "private"
                            : v.contains(".") ? "global" : "other");
                    case "requiredSplitTypes", "splitTypes" -> at;
                    case "type" -> el.equals("module") ? "dist:module type=" + v : null;
                    case "onDemand", "instant" -> el.equals("module") ? "dist:module " + at : null;
                    case "name" -> switch (el) {
                        case "uses-library" -> "uses-library " + v;
                        case "uses-native-library" -> "uses-native-library " + v;
                        case "meta-data" -> v.startsWith("com.android.vending.splits")
                                || v.startsWith("com.android.dynamic.apk")
                                ? "meta-data " + v : null;
                        default -> null;
                    };
                    case "split" -> !el.equals("manifest") ? null
                            : code ? "feature split" : "config/asset split";
                    default -> null;
                };
                if (d != null) hits.add(new Match(MANIFEST, d));
            }
        } catch (java.util.zip.ZipException e) {
            System.err.println("behaviors: " + apk + ": " + e.getMessage());
        }
    }

    /**
     * The attributes of a binary XML file: {element, attribute, value} with the value's raw
     * string or, for typed values, its decimal or boolean form.
     */
    static List<String[]> axmlAttributes(byte[] b) {
        java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(b)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        List<String[]> out = new ArrayList<>();
        String[] pool = new String[0];
        int pos = buf.getShort(2) & 0xffff;
        while (pos + 8 <= b.length) {
            int type = buf.getShort(pos) & 0xffff, header = buf.getShort(pos + 2) & 0xffff;
            int size = buf.getInt(pos + 4);
            if (size <= 0) break;
            if (type == 0x0001) {
                pool = stringPool(buf, pos);
            } else if (type == 0x0102) {
                int ext = pos + header;
                String el = str(pool, buf.getInt(ext + 4));
                int start = buf.getShort(ext + 8) & 0xffff, step = buf.getShort(ext + 10) & 0xffff;
                int count = buf.getShort(ext + 12) & 0xffff;
                for (int i = 0; i < count; i++) {
                    int a = ext + start + i * step;
                    String name = str(pool, buf.getInt(a + 4));
                    int raw = buf.getInt(a + 8);
                    int dtype = buf.get(a + 15) & 0xff, data = buf.getInt(a + 16);
                    String v = raw >= 0 ? str(pool, raw)
                            : dtype == 0x12 ? String.valueOf(data != 0)
                            : dtype == 0x03 ? str(pool, data) : String.valueOf(data);
                    out.add(new String[] {el, name, v});
                }
            }
            pos += size;
        }
        return out;
    }

    private static String str(String[] pool, int i) {
        return i >= 0 && i < pool.length ? pool[i] : "";
    }

    private static String[] stringPool(java.nio.ByteBuffer buf, int pos) {
        int count = buf.getInt(pos + 8), flags = buf.getInt(pos + 16);
        int strings = pos + buf.getInt(pos + 20);
        boolean utf8 = (flags & 0x100) != 0;
        String[] out = new String[count];
        for (int i = 0; i < count; i++) {
            int p = strings + buf.getInt(pos + (buf.getShort(pos + 2) & 0xffff) + i * 4);
            if (utf8) {
                p += (buf.get(p) & 0x80) != 0 ? 2 : 1;
                int len = buf.get(p) & 0xff;
                if ((len & 0x80) != 0) {
                    len = (len & 0x7f) << 8 | (buf.get(p + 1) & 0xff);
                    p++;
                }
                p++;
                byte[] s = new byte[len];
                buf.get(p, s);
                out[i] = new String(s, java.nio.charset.StandardCharsets.UTF_8);
            } else {
                int len = buf.getShort(p) & 0xffff;
                if ((len & 0x8000) != 0) {
                    len = (len & 0x7fff) << 16 | (buf.getShort(p + 2) & 0xffff);
                    p += 2;
                }
                p += 2;
                char[] s = new char[len];
                for (int k = 0; k < len; k++) s[k] = buf.getChar(p + 2 * k);
                out[i] = new String(s);
            }
        }
        return out;
    }
}
