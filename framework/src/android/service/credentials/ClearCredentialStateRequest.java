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
// Derived from AOSP frameworks/base/core/java/android/service/credentials/ClearCredentialStateRequest.java @ android-15.0.0_r36

package android.service.credentials;

import static java.util.Objects.requireNonNull;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * A request class for clearing a user's credential state.
 * Providers must clear the credential state when they receive this request.
 */
public final class ClearCredentialStateRequest implements Parcelable {
    /** The request data. */
    private final CallingAppInfo mCallingAppInfo;

    /** The request data. */
    private final Bundle mData;

    /** Returns the request data. */
    public Bundle getData() {
        return mData;
    }

    /** Returns the calling app info containing information pertaining to the calling app. */
    public CallingAppInfo getCallingAppInfo() {
        return mCallingAppInfo;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeTypedObject(mCallingAppInfo, flags);
        dest.writeBundle(mData);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public String toString() {
        return "ClearCredentialStateRequest {callingAppInfo="
                + mCallingAppInfo.toString() + " }, {data= " + mData + "}";
    }

    /**
     * Constructs a {@link ClearCredentialStateRequest}.
     *
     * @param data the request data
     */
    public ClearCredentialStateRequest(CallingAppInfo callingAppInfo,
            Bundle data) {
        mCallingAppInfo = requireNonNull(
                callingAppInfo, "callingAppInfo must not be null");
        mData = requireNonNull(data, "data must not be null");
    }

    private ClearCredentialStateRequest(Parcel in) {
        mCallingAppInfo = in.readTypedObject(CallingAppInfo.CREATOR);
        Bundle data = in.readBundle();
        mData = data;
    }

    public static final Creator<ClearCredentialStateRequest> CREATOR =
            new Creator<ClearCredentialStateRequest>() {
        @Override
        public ClearCredentialStateRequest[] newArray(int size) {
            return new ClearCredentialStateRequest[size];
        }

        @Override
        public ClearCredentialStateRequest createFromParcel(Parcel in) {
            return new ClearCredentialStateRequest(in);
        }
    };
}
