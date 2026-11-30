/*
 * Copyright (C) 2006 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/core/java/android/os/FileObserver.java @ android-15.0.0_r36

package android.os;

import android.util.Log;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

/**
 * Monitors files with Linux inotify. One watcher thread per process reads every event and
 * calls the observers' {@link #onEvent} on it. Unlike Android, observers of the same file
 * share its watch: each sees only its own mask's events, and stopping one leaves the others
 * watching.
 */
public abstract class FileObserver {
    public static final int ACCESS = 0x00000001;
    public static final int MODIFY = 0x00000002;
    public static final int ATTRIB = 0x00000004;
    public static final int CLOSE_WRITE = 0x00000008;
    public static final int CLOSE_NOWRITE = 0x00000010;
    public static final int OPEN = 0x00000020;
    public static final int MOVED_FROM = 0x00000040;
    public static final int MOVED_TO = 0x00000080;
    public static final int CREATE = 0x00000100;
    public static final int DELETE = 0x00000200;
    public static final int DELETE_SELF = 0x00000400;
    public static final int MOVE_SELF = 0x00000800;

    public static final int ALL_EVENTS = ACCESS | MODIFY | ATTRIB | CLOSE_WRITE
            | CLOSE_NOWRITE | OPEN | MOVED_FROM | MOVED_TO | DELETE | CREATE
            | DELETE_SELF | MOVE_SELF;

    private static final String LOG_TAG = "FileObserver";

    /** inotify: the watch was removed (explicitly, or the file is gone). */
    private static final int IN_IGNORED = 0x00008000;

    /** The process's watcher thread: blocks in inotify's read and dispatches events. */
    private static final class ObserverThread extends Thread {
        static {
            droiduin.Native.bind(FileObserver.ObserverThread.class);
        }

        /** One watched inode's observers (an observer listing a file twice is in it twice). */
        private static final class Watch {
            final WeakReference<FileObserver> observer;
            final int mask;

            Watch(WeakReference<FileObserver> observer, int mask) {
                this.observer = observer;
                this.mask = mask;
            }
        }

        private final HashMap<Integer, ArrayList<Watch>> mWatches = new HashMap<>();

        ObserverThread() {
            super("FileObserver");
            setDaemon(true);
        }

        @Override
        public void run() {
            nObserve();
            Log.e(LOG_TAG, "inotify failed; file observers stopped");
        }

        int[] startWatching(List<File> files, int mask, FileObserver observer) {
            final int count = files.size();
            final int[] wfds = new int[count];
            final WeakReference<FileObserver> ref = new WeakReference<>(observer);
            synchronized (mWatches) {
                for (int i = 0; i < count; ++i) {
                    final int wd = nAddWatch(files.get(i).getAbsolutePath(), mask);
                    wfds[i] = wd;
                    if (wd >= 0) {
                        mWatches.computeIfAbsent(wd, k -> new ArrayList<>())
                                .add(new Watch(ref, mask));
                    }
                }
            }
            return wfds;
        }

        void stopWatching(int[] descriptors, FileObserver observer) {
            synchronized (mWatches) {
                for (int wd : descriptors) {
                    final ArrayList<Watch> watches = mWatches.get(wd);
                    if (watches == null) {
                        continue;
                    }
                    for (int i = 0; i < watches.size(); i++) {
                        final FileObserver o = watches.get(i).observer.get();
                        if (o == observer || o == null) {
                            watches.remove(i);
                            break;
                        }
                    }
                    if (watches.isEmpty()) {
                        mWatches.remove(wd);
                        nRemoveWatch(wd);
                    }
                }
            }
        }

        /** Called by {@link #nObserve} on this thread for each inotify event. */
        void onEvent(int wd, int mask, String path) {
            final ArrayList<FileObserver> targets = new ArrayList<>(1);
            synchronized (mWatches) {
                final ArrayList<Watch> watches = mWatches.get(wd);
                if (watches == null) {
                    return; // a late event of a removed watch
                }
                final int event = mask & ALL_EVENTS;
                for (int i = watches.size() - 1; i >= 0; i--) {
                    final Watch w = watches.get(i);
                    final FileObserver o = w.observer.get();
                    if (o == null) {
                        watches.remove(i);
                    } else if (event == 0 || (event & w.mask) != 0) {
                        targets.add(0, o);
                    }
                }
                if ((mask & IN_IGNORED) != 0) {
                    mWatches.remove(wd); // the kernel dropped the watch
                } else if (watches.isEmpty()) {
                    mWatches.remove(wd);
                    nRemoveWatch(wd);
                }
            }
            // Call out without the lock held.
            for (FileObserver observer : targets) {
                try {
                    observer.onEvent(mask, path);
                } catch (Throwable throwable) {
                    Log.wtf(LOG_TAG, "Unhandled exception in FileObserver " + observer, throwable);
                }
            }
        }

        /** Adds {@code mask} to the path's watch: its descriptor, or -1. */
        private native int nAddWatch(String path, int mask);
        private native void nRemoveWatch(int wd);
        /** Reads events until inotify fails, calling {@link #onEvent} for each. */
        private native void nObserve();
    }

    private static ObserverThread sObserverThread;

    private static synchronized ObserverThread observerThread() {
        if (sObserverThread == null) {
            sObserverThread = new ObserverThread();
            sObserverThread.start();
        }
        return sObserverThread;
    }

    private final List<File> mFiles;
    private int[] mDescriptors;
    private final int mMask;

    @Deprecated
    public FileObserver(String path) {
        this(new File(path));
    }

    public FileObserver(File file) {
        this(Arrays.asList(file));
    }

    public FileObserver(List<File> files) {
        this(files, ALL_EVENTS);
    }

    @Deprecated
    public FileObserver(String path, int mask) {
        this(new File(path), mask);
    }

    public FileObserver(File file, int mask) {
        this(Arrays.asList(file), mask);
    }

    public FileObserver(List<File> files, int mask) {
        mFiles = files;
        mMask = mask;
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void finalize() {
        stopWatching();
    }

    /** Starts watching, if not already; paths that don't exist are skipped. */
    public void startWatching() {
        if (mDescriptors == null) {
            mDescriptors = observerThread().startWatching(mFiles, mMask, this);
        }
    }

    public void stopWatching() {
        if (mDescriptors != null) {
            observerThread().stopWatching(mDescriptors, this);
            mDescriptors = null;
        }
    }

    /**
     * An event on the watch thread: {@code event} is the raw inotify mask (callers mask it
     * with {@link #ALL_EVENTS}), {@code path} the name relative to a watched directory, or
     * null for the watched path itself.
     */
    public abstract void onEvent(int event, String path);
}
