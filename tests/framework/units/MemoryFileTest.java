import android.os.MemoryFile;
import android.os.ParcelFileDescriptor;
import android.os.SharedMemory;

import java.io.File;
import java.io.FileDescriptor;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

/**
 * MemoryFile.getFileDescriptor() is hidden but public in AOSP: Firefox's mozglue.SharedMemory
 * (the buffers between its tab and media processes) reflects on it without setAccessible.
 * Creating a MemoryFile takes natives this JVM lacks, so one is put together over a plain file.
 */
public class MemoryFileTest {
    public static void main(String[] args) throws Exception {
        File file = File.createTempFile("memoryfile", null);
        try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(file,
                ParcelFileDescriptor.MODE_READ_WRITE)) {
            Constructor<SharedMemory> shared = SharedMemory.class.getDeclaredConstructor(
                    ParcelFileDescriptor.class, int.class);
            shared.setAccessible(true);
            Field unsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            unsafe.setAccessible(true);
            Object mf = ((sun.misc.Unsafe) unsafe.get(null)).allocateInstance(MemoryFile.class);
            Field memory = MemoryFile.class.getDeclaredField("mSharedMemory");
            memory.setAccessible(true);
            memory.set(mf, shared.newInstance(pfd, 16));

            for (var m : new java.lang.reflect.Method[] {
                    MemoryFile.class.getMethod("getFileDescriptor"),
                    MemoryFile.class.getDeclaredMethod("getFileDescriptor")}) {
                FileDescriptor fd = (FileDescriptor) m.invoke(mf);
                if (fd != pfd.getFileDescriptor() || !fd.valid()) {
                    throw new AssertionError("getFileDescriptor: " + fd);
                }
            }
        } finally {
            file.delete();
        }
        System.out.println("ok MemoryFile.getFileDescriptor");
    }
}
