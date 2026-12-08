import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Rewrites a dex jar's {@code classes.dex} so class CLASS's argument-less {@code
 * super.METHOD()} calls name CLASS itself as the method's class, not its superclass: an
 * {@code invoke-super} of the current class's own method id, which d8 never emits (other
 * dex writers do). ART starts the lookup at the superclass either way.
 *
 * <p>usage: java SelfSuper.java DEXJAR CLASS METHOD (CLASS as a binary name, e.g. Outer$Sub)
 */
public class SelfSuper {
    public static void main(String[] args) throws IOException {
        String cls = "L" + args[1].replace('.', '/') + ";";
        try (FileSystem zip = FileSystems.newFileSystem(Path.of(args[0]))) {
            Path dex = zip.getPath("classes.dex");
            byte[] b = Files.readAllBytes(dex);
            ByteBuffer d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
            int strings = d.getInt(0x3c), types = d.getInt(0x44);
            int count = d.getInt(0x58), methods = d.getInt(0x5c);
            // The method ids named METHOD: CLASS's own, and the others' (by proto).
            int own = -1;
            for (int i = 0; i < count; i++) {
                if (name(d, strings, d.getInt(methods + 8 * i + 4)).equals(args[2])
                        && name(d, strings, d.getInt(types + 4 * d.getChar(methods + 8 * i)))
                                .equals(cls)) {
                    own = i;
                }
            }
            if (own < 0) throw new IOException("no method id " + cls + "." + args[2]);
            int patched = 0;
            // invoke-super {vN} (6f 10), method id, registers: of another class's METHOD.
            for (int at = d.getInt(0x6c); at + 6 <= b.length; at += 2) {
                int id = d.getChar(at + 2);
                if (b[at] != 0x6f || b[at + 1] != 0x10 || id >= count || id == own
                        || d.getInt(methods + 8 * id + 4) != d.getInt(methods + 8 * own + 4)
                        || d.getChar(methods + 8 * id + 2) != d.getChar(methods + 8 * own + 2)) {
                    continue;
                }
                d.putChar(at + 2, (char) own);
                patched++;
            }
            if (patched == 0) throw new IOException("no super." + args[2] + "() call");
            Files.write(dex, b);
        }
    }

    /** The string at index {@code i} (ASCII names only). */
    static String name(ByteBuffer d, int strings, int i) {
        int at = d.getInt(strings + 4 * i);
        int len = d.get(at) & 0xff; // a uleb128 below 128
        return new String(d.array(), at + 1, len, StandardCharsets.US_ASCII);
    }
}
