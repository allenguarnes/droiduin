/*
 * SPDX-FileCopyrightText: 2020, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
// Reproduced from microG GmsCore v0.3.18.252432,
// play-services-basement/src/main/aidl/com/google/android/gms/common/internal/IGmsCallbacks.aidl:
// microG answers the Clearcut logger with the first call, fused location with the third.

package com.google.android.gms.common.internal;

import android.os.Bundle;
import com.google.android.gms.common.internal.ConnectionInfo;

interface IGmsCallbacks {
    void onPostInitComplete(int statusCode, IBinder binder, in Bundle params);
    void onAccountValidationComplete(int statusCode, in Bundle params);
    void onPostInitCompleteWithConnectionInfo(int statusCode, IBinder binder, in ConnectionInfo info);
}
