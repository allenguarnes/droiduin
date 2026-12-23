package com.example.system;

import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.PhantomReference;
import java.lang.ref.ReferenceQueue;

/**
 * Who closes a descriptor: closing a detached dup leaves the original open, and a detached one
 * stays open when a stream on it is closed and when its ParcelFileDescriptor is collected (a
 * second close would hit whatever file has the number by then). A directory opens read-only.
 */
final class DescriptorOwners {
    private DescriptorOwners() {}

    static String check(File f) throws IOException, InterruptedException {
        ParcelFileDescriptor p = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        ParcelFileDescriptor.adoptFd(p.dup().detachFd()).close();
        boolean original = isOpen(p.getFd());

        InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(p);
        int number = p.detachFd();
        in.close();
        boolean afterStream = isOpen(number);
        ParcelFileDescriptor.adoptFd(number).close();

        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        PhantomReference<?>[] dropped = new PhantomReference<?>[1];
        number = openAndDetach(f, queue, dropped);
        boolean collected = false;
        for (int i = 0; i < 50 && !collected; i++) {
            System.gc();
            collected = queue.remove(100) == dropped[0];
        }
        Thread.sleep(100); // the JDK's cleaner thread
        boolean afterGc = isOpen(number);
        ParcelFileDescriptor.adoptFd(number).close();
        ParcelFileDescriptor dir = ParcelFileDescriptor.open(f.getParentFile(),
                ParcelFileDescriptor.MODE_READ_ONLY);
        number = dir.getFd();
        boolean dirOpen = isOpen(number) && dir.getStatSize() == -1;
        dir.close();
        dirOpen &= !isOpen(number);
        return "dir=" + dirOpen + " original=" + original + " afterStream=" + afterStream + " collected=" + collected
                + " afterGc=" + afterGc + " closed=" + !isOpen(number);
    }

    /** In a frame of its own, so nothing here keeps the descriptor reachable. */
    private static int openAndDetach(File f, ReferenceQueue<Object> queue,
            PhantomReference<?>[] dropped) throws IOException {
        ParcelFileDescriptor p = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        dropped[0] = new PhantomReference<Object>(p.getFileDescriptor(), queue);
        return p.detachFd();
    }

    private static boolean isOpen(int number) {
        return new File("/proc/self/fd/" + number).exists();
    }
}
