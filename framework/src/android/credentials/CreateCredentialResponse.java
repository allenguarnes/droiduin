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
// Derived from AOSP frameworks/base/core/java/android/credentials/CreateCredentialResponse.java @ android-15.0.0_r36

package android.credentials;

import static java.util.Objects.requireNonNull;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;


/**
 * A response object that encapsulates the result of a successful credential creation execution.
 */
public final class CreateCredentialResponse implements Parcelable {

    /**
     * The response data.
     */
    private final Bundle mData;

    /**
     * Returns the response data.
     */
    public Bundle getData() {
        return mData;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeBundle(mData);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public String toString() {
        return "CreateCredentialResponse {data=" + mData + "}";
    }

    /**
     * Constructs a {@link CreateCredentialResponse}.
     *
     * @param data the data associated with the credential created.
     */
    public CreateCredentialResponse(Bundle data) {
        mData = requireNonNull(data, "data must not be null");
    }

    private CreateCredentialResponse(Parcel in) {
        Bundle data = in.readBundle();
        mData = data;
        java.util.Objects.requireNonNull(mData);
    }

    public static final Parcelable.Creator<CreateCredentialResponse> CREATOR =
            new Parcelable.Creator<CreateCredentialResponse>() {
        @Override
        public CreateCredentialResponse[] newArray(int size) {
            return new CreateCredentialResponse[size];
        }

        @Override
        public CreateCredentialResponse createFromParcel(Parcel in) {
            return new CreateCredentialResponse(in);
        }
    };
}
