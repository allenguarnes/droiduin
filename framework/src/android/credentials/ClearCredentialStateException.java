/*
 * Copyright 2022 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/credentials/ClearCredentialStateException.java @ android-15.0.0_r36

package android.credentials;

import android.os.CancellationSignal;
import android.os.OutcomeReceiver;

import com.android.internal.util.Preconditions;

import java.util.concurrent.Executor;

/**
 * Represents an error encountered during the
 * {@link CredentialManager#clearCredentialState(ClearCredentialStateRequest,
 * CancellationSignal, Executor, OutcomeReceiver)} operation.
 */
public class ClearCredentialStateException extends Exception {
    /**
     * The error type value for when the given operation failed due to an unknown reason.
     */
    public static final String TYPE_UNKNOWN =
            "android.credentials.ClearCredentialStateException.TYPE_UNKNOWN";

    private final String mType;

    /** Returns the specific exception type. */
    public String getType() {
        return mType;
    }

    /**
     * Constructs a {@link ClearCredentialStateException}.
     *
     * @throws IllegalArgumentException If type is empty.
     */
    public ClearCredentialStateException(String type, String message) {
        this(type, message, null);
    }

    /**
     * Constructs a {@link ClearCredentialStateException}.
     *
     * @throws IllegalArgumentException If type is empty.
     */
    public ClearCredentialStateException(
            String type, String message, Throwable cause) {
        super(message, cause);
        this.mType = Preconditions.checkStringNotEmpty(type,
                "type must not be empty");
    }

    /**
     * Constructs a {@link ClearCredentialStateException}.
     *
     * @throws IllegalArgumentException If type is empty.
     */
    public ClearCredentialStateException(String type, Throwable cause) {
        this(type, null, cause);
    }

    /**
     * Constructs a {@link ClearCredentialStateException}.
     *
     * @throws IllegalArgumentException If type is empty.
     */
    public ClearCredentialStateException(String type) {
        this(type, null, null);
    }
}
