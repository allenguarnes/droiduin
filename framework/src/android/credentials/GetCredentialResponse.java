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
// Derived from AOSP frameworks/base/core/java/android/credentials/GetCredentialResponse.java @ android-15.0.0_r36

package android.credentials;

import static java.util.Objects.requireNonNull;

import android.os.Parcel;
import android.os.Parcelable;


/**
 * A response object that encapsulates the credential successfully retrieved from the user.
 */
public final class GetCredentialResponse implements Parcelable {

    /**
     * The credential that can be used to authenticate the user.
     */
    private final Credential mCredential;


    /**
     * Returns the credential that can be used to authenticate the user, or {@code null} if no
     * credential is available.
     */
    public Credential getCredential() {
        return mCredential;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeTypedObject(mCredential, flags);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public String toString() {
        return "GetCredentialResponse {" + "credential=" + mCredential + "}";
    }

    /**
     * Constructs a {@link GetCredentialResponse}.
     *
     * @param credential the credential successfully retrieved from the user.
     */
    public GetCredentialResponse(Credential credential) {
        mCredential = requireNonNull(credential, "credential must not be null");
    }

    private GetCredentialResponse(Parcel in) {
        Credential credential = in.readTypedObject(Credential.CREATOR);
        mCredential = credential;
        java.util.Objects.requireNonNull(mCredential);
    }

    public static final Parcelable.Creator<GetCredentialResponse> CREATOR =
            new Parcelable.Creator<GetCredentialResponse>() {
        @Override
        public GetCredentialResponse[] newArray(int size) {
            return new GetCredentialResponse[size];
        }

        @Override
        public GetCredentialResponse createFromParcel(Parcel in) {
            return new GetCredentialResponse(in);
        }
    };
}
