import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Key;
import java.security.ProviderException;
import java.security.cert.Certificate;
import java.util.Arrays;

import javax.crypto.spec.SecretKeySpec;

/**
 * The Android Keystore's file sealed with a key ({@code DKS2}): it round-trips without its keys
 * in the clear, a plain file ({@code DKS1}) is read and sealed at the next write, a missing or
 * wrong key and a changed file are refused with the file left as it was, and without a key the
 * file stays plain.
 */
public class KeystoreSealTest {
    private static final byte[] KEY = bytes(32, 1);
    private static final byte[] SECRET = bytes(32, 100);

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory(Path.of("target/unittest"), "keystore-seal");
        Path file = dir.resolve("keystore");

        // Without a key: plain, and read back so.
        put(open(file, null), "plain");
        check(magic(file).equals("DKS1"), "plain magic " + magic(file));
        check(contains(Files.readAllBytes(file), SECRET), "plain material");
        check(has(open(file, null), "plain"), "plain round trip");

        // With one: the plain file is read, and sealed by the next write.
        Object store = open(file, KEY);
        check(has(store, "plain"), "plain file read with a key");
        check(magic(file).equals("DKS1"), "reading changed the file");
        put(store, "sealed");
        byte[] first = Files.readAllBytes(file);
        check(magic(file).equals("DKS2"), "sealed magic " + magic(file));
        check(!contains(first, SECRET), "material in the clear");
        Object again = open(file, KEY);
        check(has(again, "plain") && has(again, "sealed"), "sealed round trip");

        // Each write has its own IV.
        put(again, "sealed");
        byte[] second = Files.readAllBytes(file);
        check(!Arrays.equals(first, 4, 16, second, 4, 16), "IV used twice");

        // Never opened with another key or none, and never overwritten then.
        refused(open(file, bytes(32, 2)), file, "wrong key");
        refused(open(file, null), file, "no key");
        for (int at : new int[] {5, 20, second.length - 1}) { // IV, content, tag
            byte[] changed = second.clone();
            changed[at] ^= 1;
            Files.write(file, changed);
            refused(open(file, KEY), file, "changed byte " + at);
        }
        Files.write(file, Arrays.copyOf(second, 10));
        refused(open(file, KEY), file, "cut short");

        Files.write(file, second);
        check(has(open(file, KEY), "sealed"), "the right key still opens it");
        System.out.println("ok keystore seal");
    }

    /** Reads and writes both throw, each time, and leave {@code file} alone. */
    private static void refused(Object store, Path file, String what) throws Exception {
        byte[] before = Files.readAllBytes(file);
        for (int i = 0; i < 2; i++) {
            try {
                has(store, "sealed");
                check(false, what + ": read");
            } catch (ProviderException expected) {
            }
            try {
                put(store, "new");
                check(false, what + ": written");
            } catch (ProviderException expected) {
            }
        }
        check(Arrays.equals(before, Files.readAllBytes(file)), what + ": file changed");
    }

    private static final Class<?> STORE = type("droiduin.security.Keystore");
    private static final Class<?> ENTRY = type("droiduin.security.Keystore$Entry");

    private static Class<?> type(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new AssertionError(e);
        }
    }

    private static Object open(Path file, byte[] key) throws Exception {
        Constructor<?> c = STORE.getDeclaredConstructor(File.class, byte[].class);
        c.setAccessible(true);
        return c.newInstance(file.toFile(), key);
    }

    private static void put(Object store, String alias) throws Exception {
        Constructor<?> c = ENTRY.getDeclaredConstructors()[0];
        c.setAccessible(true);
        Object entry = c.newInstance(2, 1L, new SecretKeySpec(SECRET, "AES"),
                new Certificate[0], 3);
        call(STORE.getDeclaredMethod("put", String.class, ENTRY), store, alias, entry);
    }

    /** Whether {@code alias} holds {@link #SECRET}. */
    private static boolean has(Object store, String alias) throws Exception {
        Object entry = call(STORE.getDeclaredMethod("entry", String.class), store, alias);
        if (entry == null) return false;
        Key key = (Key) call(ENTRY.getDeclaredMethod("key"), entry);
        return Arrays.equals(key.getEncoded(), SECRET);
    }

    private static Object call(Method m, Object on, Object... args) throws Exception {
        m.setAccessible(true);
        try {
            return m.invoke(on, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException cause) throw cause;
            throw e;
        }
    }

    private static String magic(Path file) throws Exception {
        return new String(Files.readAllBytes(file), 0, 4, StandardCharsets.US_ASCII);
    }

    private static boolean contains(byte[] all, byte[] part) {
        for (int i = 0; i + part.length <= all.length; i++) {
            if (Arrays.equals(all, i, i + part.length, part, 0, part.length)) return true;
        }
        return false;
    }

    private static byte[] bytes(int n, int from) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = (byte) (from + i);
        return b;
    }
}
