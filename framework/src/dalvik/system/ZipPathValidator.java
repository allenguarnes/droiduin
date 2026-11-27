/*
 * Copyright (C) 2022 The Android Open Source Project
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
// Derived from AOSP libcore/dalvik/src/main/java/dalvik/system/ZipPathValidator.java @ android-15.0.0_r36

package dalvik.system;

import java.util.Objects;
import java.util.zip.ZipException;

/**
 * Enables validation of zip file entry paths to prevent exploitation of the path traversal
 * vulnerability, e.g. zip path entries containing ".." or "/".
 * <p>
 * The default implementation accepts all zip file entry paths without raising any exceptions.
 * The launcher sets {@code SafeZipPathValidatorCallback} for apps targeting Android 14 or
 * later, as {@code ActivityThread} does. Libcore's {@code ZipInputStream.getNextEntry} and
 * {@code ZipFile} constructors call the callback; here the translator makes apps' zip streams
 * and files {@code droiduin.runtime}'s subclasses of the JDK's, which do.
 */
public final class ZipPathValidator {

    /** Default implementation of the {@link Callback} interface which accepts all paths. */
    @droiduin.Internal
    public static final Callback DEFAULT = new Callback() {};

    private static volatile Callback sInstance = DEFAULT;

    /**
     * Clears the current validation mechanism by setting the current callback instance to a
     * default validation.
     */
    public static void clearCallback() {
        sInstance = DEFAULT;
    }

    /** Sets the current callback implementation for zip paths. */
    public static void setCallback(Callback callback) {
        sInstance = Objects.requireNonNull(callback);
    }

    /** Retrieves the current validator set by {@link #setCallback(Callback)}. */
    @droiduin.Internal
    public static Callback getInstance() {
        return sInstance;
    }

    /** Returns true if the current validator is the default implementation {@link #DEFAULT}. */
    @droiduin.Internal
    public static boolean isClear() {
        return sInstance.equals(DEFAULT);
    }

    /**
     * Interface that defines the core validation mechanism when accessing zip file entry paths.
     */
    public interface Callback {
        /**
         * Called to check the validity of the path of a zip entry. The default implementation
         * accepts all paths without raising any exceptions.
         */
        default void onZipEntryAccess(String path) throws ZipException {}
    }

    private ZipPathValidator() {}
}
