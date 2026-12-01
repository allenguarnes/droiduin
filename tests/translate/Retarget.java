import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Rewrites a class file so its constructor calls on class FROM name class TO instead
 * (every {@code Methodref FROM.<init>}), for constructor calls javac never emits: R8's
 * calls of an ancestor's constructor on a new instance or on {@code this}. The result
 * fails JVM verification, as R8's output does; ART accepts it.
 *
 * <p>With {@code all}, every use of class FROM names TO instead (its class constant: casts
 * and member owners), for a FROM used nowhere else: R8's calls of an inherited protected
 * member on a receiver typed as its declaring class, from another package.
 *
 * <p>With {@code receiver}, TO is a method name instead: every {@code super.TO()} call of
 * class FROM's argument-less method ({@code aload_0} right before {@code invokespecial
 * FROM.TO}) takes its receiver from local 1 instead of {@code this}: R8's {@code
 * invoke-super} on another object than {@code this}.
 *
 * <p>With {@code noinit}, FROM and TO are ignored: the class's constructors are removed, as
 * R8 removes those of a class it never instantiates (subclasses then call past it).
 *
 * <p>With {@code noretention}, FROM and TO are ignored: the annotation type loses its
 * {@code @Retention} (renamed to an annotation type that doesn't exist, which the JVM and d8
 * skip), as R8 strips it.
 *
 * <p>usage: java Retarget.java CLASSFILE FROM TO [all|receiver|noinit|noretention] (internal names, e.g.
 * java/lang/Object)
 */
public class Retarget {
    public static void main(String[] args) throws IOException {
        Path path = Path.of(args[0]);
        String from = args[1], to = args[2];
        boolean all = args.length > 3 && args[3].equals("all");
        byte[] b = Files.readAllBytes(path);
        int count = u2(b, 8);
        int[] offset = new int[count];
        int pos = 10;
        for (int i = 1; i < count; i++) {
            offset[i] = pos;
            int tag = b[pos] & 0xff;
            switch (tag) {
                case 1 -> pos += 3 + u2(b, pos + 1);
                case 7, 8, 16, 19, 20 -> pos += 3;
                case 15 -> pos += 4;
                case 3, 4, 9, 10, 11, 12, 17, 18 -> pos += 5;
                case 5, 6 -> { pos += 9; i++; }
                default -> throw new IOException("constant tag " + tag);
            }
        }
        int end = pos;
        if (all) {
            renameClass(path, b, offset, count, end, from, to);
            return;
        }
        if (args.length > 3 && args[3].equals("noinit")) {
            removeInits(path, b, offset, end);
            return;
        }
        if (args.length > 3 && args[3].equals("noretention")) {
            String retention = "Ljava/lang/annotation/Retention;";
            for (int i = 1; i < count; i++) {
                if (offset[i] != 0 && b[offset[i]] == 1 && utf8(b, offset, i).equals(retention)) {
                    b[offset[i] + 3 + retention.indexOf("Retention")] = 'X';
                    Files.write(path, b);
                    return;
                }
            }
            throw new IOException(path + ": no @Retention");
        }
        if (args.length > 3 && args[3].equals("receiver")) {
            superReceiver(path, b, offset, end, from, to);
            return;
        }
        int target = 0;
        for (int i = 1; i < count; i++) {
            if (offset[i] != 0 && b[offset[i]] == 7 && utf8(b, offset, u2(b, offset[i] + 1)).equals(to)) {
                target = i;
            }
        }
        ByteArrayOutputStream extra = new ByteArrayOutputStream();
        if (target == 0) {
            DataOutputStream out = new DataOutputStream(extra);
            out.writeByte(1);
            out.writeUTF(to);
            out.writeByte(7);
            out.writeShort(count);
            target = count + 1;
            count += 2;
        }
        int patched = 0;
        for (int i = 1; i < offset.length; i++) {
            int o = offset[i];
            if (o == 0 || b[o] != 10) continue;
            int cls = offset[u2(b, o + 1)];
            int nat = offset[u2(b, o + 3)];
            if (utf8(b, offset, u2(b, cls + 1)).equals(from) && utf8(b, offset, u2(b, nat + 1)).equals("<init>")) {
                b[o + 1] = (byte) (target >> 8);
                b[o + 2] = (byte) target;
                patched++;
            }
        }
        if (patched == 0) throw new IOException(path + ": no constructor call on " + from);
        b[8] = (byte) (count >> 8);
        b[9] = (byte) count;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(b, 0, end);
        extra.writeTo(out);
        out.write(b, end, b.length - end);
        Files.write(path, out.toByteArray());
    }

    /** Points class constant FROM at a new UTF-8 constant TO. */
    static void renameClass(Path path, byte[] b, int[] offset, int count, int end, String from, String to)
            throws IOException {
        int patched = 0;
        for (int i = 1; i < offset.length; i++) {
            int o = offset[i];
            if (o != 0 && b[o] == 7 && utf8(b, offset, u2(b, o + 1)).equals(from)) {
                b[o + 1] = (byte) (count >> 8);
                b[o + 2] = (byte) count;
                patched++;
            }
        }
        if (patched == 0) throw new IOException(path + ": no class constant " + from);
        ByteArrayOutputStream extra = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(extra);
        data.writeByte(1);
        data.writeUTF(to);
        count++;
        b[8] = (byte) (count >> 8);
        b[9] = (byte) count;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(b, 0, end);
        extra.writeTo(out);
        out.write(b, end, b.length - end);
        Files.write(path, out.toByteArray());
    }

    /** Points the receiver of each {@code super.name()} call on FROM at local 1. */
    static void superReceiver(Path path, byte[] b, int[] offset, int end, String from, String name)
            throws IOException {
        int patched = 0;
        for (int i = 1; i < offset.length; i++) {
            int o = offset[i];
            if (o == 0 || b[o] != 10) continue;
            int cls = offset[u2(b, o + 1)];
            int nat = offset[u2(b, o + 3)];
            if (!utf8(b, offset, u2(b, cls + 1)).equals(from) || !utf8(b, offset, u2(b, nat + 1)).equals(name)) {
                continue;
            }
            for (int at = end; at + 3 < b.length; at++) {
                if (b[at] == 0x2a && (b[at + 1] & 0xff) == 0xb7 && u2(b, at + 2) == i) {
                    b[at] = 0x2b;
                    patched++;
                }
            }
        }
        if (patched == 0) throw new IOException(path + ": no super." + name + "() call on " + from);
        Files.write(path, b);
    }

    /** Drops the class's {@code <init>} methods. */
    static void removeInits(Path path, byte[] b, int[] offset, int end) throws IOException {
        int pos = end + 6;
        pos += 2 + 2 * u2(b, pos); // interfaces
        pos = skipMembers(b, pos); // fields
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(b, 0, pos);
        int count = u2(b, pos), kept = 0;
        ByteArrayOutputStream methods = new ByteArrayOutputStream();
        int at = pos + 2;
        for (int i = 0; i < count; i++) {
            int next = skipMember(b, at);
            if (!utf8(b, offset, u2(b, at + 2)).equals("<init>")) {
                methods.write(b, at, next - at);
                kept++;
            }
            at = next;
        }
        if (kept == count) throw new IOException(path + ": no constructor");
        out.write(kept >> 8);
        out.write(kept);
        methods.writeTo(out);
        out.write(b, at, b.length - at);
        Files.write(path, out.toByteArray());
    }

    /** The end of the fields or methods table at {@code at} (its count first). */
    static int skipMembers(byte[] b, int at) {
        int count = u2(b, at);
        at += 2;
        for (int i = 0; i < count; i++) {
            at = skipMember(b, at);
        }
        return at;
    }

    /** The end of the field or method at {@code at}. */
    static int skipMember(byte[] b, int at) {
        int attributes = u2(b, at + 6);
        at += 8;
        for (int j = 0; j < attributes; j++) {
            at += 6 + ((b[at + 2] & 0xff) << 24 | (b[at + 3] & 0xff) << 16 | u2(b, at + 4));
        }
        return at;
    }

    static int u2(byte[] b, int at) {
        return (b[at] & 0xff) << 8 | (b[at + 1] & 0xff);
    }

    static String utf8(byte[] b, int[] offset, int index) {
        int o = offset[index];
        return new String(b, o + 3, u2(b, o + 1), StandardCharsets.UTF_8);
    }
}
