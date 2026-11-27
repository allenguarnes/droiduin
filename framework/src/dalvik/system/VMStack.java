/*
 * Copyright (C) 2007 The Android Open Source Project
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


// Derived from AOSP libcore/libart/src/main/java/dalvik/system/VMStack.java @ android-15.0.0_r36

package dalvik.system;

import java.util.Optional;

/**
 * Provides a limited interface to the Dalvik VM stack. This class is mostly
 * used for implementing security checks.
 *
 * <p>Droiduin: ART's natives become {@link StackWalker} walks, which skip reflection frames
 * as ART's do. The framework's own classes count as the boot class path's, as on Android.
 * {@code getAnnotatedThreadStackTrace} (lock annotations) is left out.
 *
 * @hide
 */
public final class VMStack {
    private static final StackWalker WALKER =
            StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private VMStack() {
    }

    /**
     * Returns the defining class loader of the caller's caller.
     *
     * @return the requested class loader, or {@code null} if this is the
     *         bootstrap class loader.
     * @deprecated Use {@code ClassLoader.getClassLoader(sun.reflect.Reflection.getCallerClass())}.
     *         Note that that can return {@link BootClassLoader} on Android where the RI
     *         would have returned null.
     *
     * @hide
     */
    @Deprecated
    public static ClassLoader getCallingClassLoader() {
        // Frames: this method, its caller, the caller's caller.
        Class<?> c = classAt(2);
        return c == null ? null : c.getClassLoader();
    }

    /**
     * Returns the class of the caller's caller.
     *
     * @return the requested class, or {@code null}.
     * @deprecated Use {@link sun.reflect.Reflection#getCallerClass()}.
     *
     * @hide
     */
    @Deprecated
    public static Class<?> getStackClass1() {
        return getStackClass2();
    }

    /**
     * Returns the class of the caller's caller's caller.
     *
     * @return the requested class, or {@code null}.
     *
     * @hide
     */
    public static Class<?> getStackClass2() {
        return classAt(3);
    }

    /**
     * Returns the first ClassLoader on the call stack that isn't the
     * bootstrap class loader.
     *
     * @hide
     */
    public static ClassLoader getClosestUserClassLoader() {
        ClassLoader boot = VMStack.class.getClassLoader();
        return WALKER.walk(s -> s.map(f -> f.getDeclaringClass().getClassLoader())
                .filter(l -> l != null && l != boot)
                .findFirst())
                .orElse(null);
    }

    /**
     * Retrieves the stack trace from the specified thread.
     *
     * @param t
     *      thread of interest
     * @return an array of stack trace elements, or null if the thread
     *      doesn't have a stack trace (e.g. because it exited)
     *
     * @hide
     */
    public static StackTraceElement[] getThreadStackTrace(Thread t) {
        StackTraceElement[] trace = t.getStackTrace();
        return trace.length == 0 && !t.isAlive() ? null : trace;
    }

    /**
     * Retrieves a partial stack trace from the specified thread into
     * the provided array.
     *
     * @param t
     *      thread of interest
     * @param stackTraceElements
     *      preallocated array for use when only the top of stack is
     *      desired. Unused elements will be filled with null values.
     * @return the number of elements filled
     *
     * @hide
     */
    public static int fillStackTraceElements(Thread t,
        StackTraceElement[] stackTraceElements) {
        StackTraceElement[] trace = t.getStackTrace();
        int n = Math.min(trace.length, stackTraceElements.length);
        System.arraycopy(trace, 0, stackTraceElements, 0, n);
        java.util.Arrays.fill(stackTraceElements, n, stackTraceElements.length, null);
        return n;
    }

    /**
     * The class of frame {@code depth} counted from this method's caller (0), or null when
     * the stack is not that deep.
     */
    private static Class<?> classAt(int depth) {
        // Skips this method's own frame too.
        Optional<StackWalker.StackFrame> frame =
                WALKER.walk(s -> s.skip(depth + 1L).findFirst());
        return frame.map(StackWalker.StackFrame::getDeclaringClass).orElse(null);
    }
}
