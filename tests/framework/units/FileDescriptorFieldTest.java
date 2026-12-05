import java.io.FileDescriptor;
import java.lang.reflect.Field;

import droiduin.runtime.ClassLoaders;

/**
 * Apps reflect on Android's name for a FileDescriptor's number, {@code descriptor}, to look up
 * {@code /proc/self/fd/<n>} (Shopee's security SDK); translated getDeclaredField calls give
 * HotSpot's {@code fd} for it.
 */
public class FileDescriptorFieldTest {
    public static void main(String[] args) throws Exception {
        Field f = ClassLoaders.getDeclaredField(FileDescriptor.class, "descriptor");
        if (f.getType() != int.class || f.getDeclaringClass() != FileDescriptor.class) {
            throw new AssertionError("descriptor: " + f);
        }
        if (!FileDescriptor.class.getModule().isOpen("java.io", ClassLoaders.class.getModule())) {
            System.out.println("ok FileDescriptor.descriptor (java.io closed on this JVM)");
            return;
        }
        f.setAccessible(true);
        if (f.getInt(FileDescriptor.err) != 2) {
            throw new AssertionError("descriptor of err: " + f.getInt(FileDescriptor.err));
        }
        System.out.println("ok FileDescriptor.descriptor");
    }
}
