package droiduin.runtime;

import dalvik.system.BaseDexClassLoader;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Loads apps' native libraries. The translator (dex2class) turns the app's
 * {@code System.loadLibrary}, {@code System.load}, {@code Runtime.loadLibrary} and
 * {@code Runtime.load} calls into calls of the methods here. The library is loaded by the
 * runtime's own ELF loader for Android (bionic) libraries ({@code crates/droiduin/src/ndk}),
 * which HotSpot's {@code dlopen}-based loader cannot load.
 *
 * <p>The library's {@code Java_*} functions are bound with {@code RegisterNatives} to the
 * native methods they name, in classes found through the caller's class loader. Then its
 * {@code JNI_OnLoad} runs from {@link JniOnLoad}, defined in that same class loader, so that
 * {@code FindClass} in {@code JNI_OnLoad} sees the app's classes, as on Android.
 */
public final class NativeLoader {
    private static final StackWalker WALKER =
            StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    /** Per class loader: its {@link JniOnLoad}'s {@code call} method. */
    private static final Map<ClassLoader, Method> TRAMPOLINES = new WeakHashMap<>();
    /** Per class: name and descriptor of its {@link CriticalNative} methods. */
    private static final ClassValue<java.util.Set<String>> CRITICAL = new ClassValue<>() {
        @Override
        protected java.util.Set<String> computeValue(Class<?> c) {
            java.util.Set<String> out = new java.util.HashSet<>();
            for (Method m : c.getDeclaredMethods()) {
                if (m.isAnnotationPresent(CriticalNative.class)) {
                    out.add(m.getName() + MethodType.methodType(m.getReturnType(),
                            m.getParameterTypes()).toMethodDescriptorString());
                }
            }
            return out;
        }
    };

    /** Set when the process ends as Android ends an app's process: no exit(). */
    private static volatile boolean sKilled;

    static {
        // NDK libraries' exit handlers (C++ static destructors) run on an attached Java
        // thread, as Android's exit() runs them on the thread that called it; HotSpot's
        // exit() runs on its VM thread, which JNI can't attach.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (!sKilled) {
                nRunExitHandlers();
            }
        }, "NdkExitHandlers"));
        // A process ended by a signal never calls exit() on Android: it ends as Android
        // kills a process (droiduin.app.Processes.end), with the signal's exit status. Where
        // the VM's exit work must run, the shutdown hooks run too, but no native exit handler
        // may run while the app's native threads still use what they destroy.
        for (String name : new String[] {"TERM", "INT", "HUP"}) {
            try {
                sun.misc.Signal.handle(new sun.misc.Signal(name), s -> {
                    sKilled = true;
                    droiduin.app.Processes.end(128 + s.getNumber());
                    System.exit(128 + s.getNumber());
                });
            } catch (IllegalArgumentException e) {
                // -Xrs, or the signal is not the JVM's to handle.
            }
        }
    }

    /**
     * The process is ending without the app calling exit: Android would kill it (its last
     * Activity finished long ago), so no native exit handler runs. The app's own
     * {@code System.exit} still runs them, as bionic's exit() does.
     */
    @droiduin.Internal
    public static void ending() {
        sKilled = true;
    }

    private NativeLoader() {}

    public static void loadLibrary(String name) {
        loadLibrary(WALKER.getCallerClass(), name);
    }

    public static void load(String path) {
        load(WALKER.getCallerClass(), path);
    }

    public static void loadLibrary(Runtime runtime, String name) {
        loadLibrary(WALKER.getCallerClass(), name);
    }

    public static void load(Runtime runtime, String path) {
        load(WALKER.getCallerClass(), path);
    }

    private static void loadLibrary(Class<?> caller, String name) {
        if (name == null) {
            throw new NullPointerException("libName == null");
        }
        ClassLoader loader = caller.getClassLoader();
        String path = loader instanceof BaseDexClassLoader dex ? dex.findLibrary(name) : null;
        if (path == null) {
            throw new UnsatisfiedLinkError(loader + " couldn't find \""
                    + System.mapLibraryName(name) + "\"");
        }
        load(caller, path);
    }

    private static synchronized void load(Class<?> caller, String path) {
        if (path == null) {
            throw new NullPointerException("path == null");
        }
        ClassLoader loader = caller.getClassLoader();
        long onLoad = nLoad(path, loader);
        if (onLoad != 0) {
            int version = callOnLoad(loader, onLoad);
            // JNI_VERSION_1_2, 1_4, 1_6 (Android accepts no others).
            if (version != 0x10002 && version != 0x10004 && version != 0x10006) {
                throw new UnsatisfiedLinkError("JNI_ERR returned from JNI_OnLoad in \""
                        + path + "\" (version 0x" + Integer.toHexString(version) + ")");
            }
        }
    }

    /** Calls {@code JNI_OnLoad} at {@code fn} from {@code loader}'s {@link JniOnLoad}. */
    private static int callOnLoad(ClassLoader loader, long fn) {
        try {
            Method call = loader == null ? null : TRAMPOLINES.get(loader);
            if (call == null && loader != null) {
                byte[] bytes;
                try (InputStream in = NativeLoader.class.getResourceAsStream("JniOnLoad.class")) {
                    bytes = in.readAllBytes();
                }
                call = nDefineTrampoline(loader, bytes).getDeclaredMethod("call", long.class);
                call.setAccessible(true);
                TRAMPOLINES.put(loader, call);
            }
            return call == null ? JniOnLoad.call(fn) : (Integer) call.invoke(null, fn);
        } catch (IOException | ReflectiveOperationException e) {
            throw new IllegalStateException("calling JNI_OnLoad failed", e);
        }
    }

    /**
     * Called by {@link #nLoad}: binds each {@code Java_} function at {@code addrs[i]} to the
     * native methods named {@code methods[i]} of class {@code classes[i]} (internal name),
     * all overloads for a short name, else those whose argument descriptor is {@code args[i]}.
     * Classes the loader cannot find (code shrinkers remove them) are skipped.
     */
    private static void bind(ClassLoader loader, String[] classes, String[] methods,
            String[] args, long[] addrs) {
        Map<String, List<Method>> natives = new HashMap<>();
        for (int i = 0; i < classes.length; i++) {
            List<Method> candidates = natives.computeIfAbsent(classes[i],
                    c -> nativeMethods(loader, c));
            for (Method m : candidates) {
                if (!m.getName().equals(methods[i])) {
                    continue;
                }
                String desc = MethodType.methodType(m.getReturnType(), m.getParameterTypes())
                        .toMethodDescriptorString();
                if (args[i] == null || desc.startsWith("(" + args[i] + ")")) {
                    nRegister(m.getDeclaringClass(), m.getName(), desc, addrs[i]);
                }
            }
        }
    }

    /**
     * Called natively by {@code RegisterNatives}: whether {@code c}'s method {@code name} with
     * descriptor {@code desc} is a {@code @CriticalNative} one.
     */
    private static boolean isCriticalNative(Class<?> c, String name, String desc) {
        java.util.Set<String> critical = CRITICAL.get(c);
        return !critical.isEmpty() && critical.contains(name + desc);
    }

    private static List<Method> nativeMethods(ClassLoader loader, String internalName) {
        List<Method> out = new ArrayList<>();
        try {
            Class<?> c = Class.forName(internalName.replace('/', '.'), false, loader);
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isNative(m.getModifiers())) {
                    out.add(m);
                }
            }
        } catch (ClassNotFoundException | LinkageError e) {
            // Not in the app (shrunk away): nothing to bind.
        }
        return out;
    }

    /**
     * Loads the library at {@code path} and its dependencies, binds their {@code Java_}
     * functions (through {@link #bind}), and returns the address of the library's
     * {@code JNI_OnLoad} if it has one and this is its first load, else 0. Throws
     * {@link UnsatisfiedLinkError} on failure.
     */
    private static native long nLoad(String path, ClassLoader loader);

    private static native void nRegister(Class<?> c, String name, String desc, long fn);

    /** Defines {@link JniOnLoad} from {@code bytes} in {@code loader} and binds its native. */
    private static native Class<?> nDefineTrampoline(ClassLoader loader, byte[] bytes);

    private static native void nRunExitHandlers();
}
