/*
 * SPDX-FileCopyrightText: 2020, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
// Reproduced from microG GmsCore v0.3.18.252432,
// play-services-basement/src/main/aidl/com/google/android/gms/common/internal/IGmsCallbacks.aidl:
// the first two calls (this test's request doesn't ask for connection info, so the third,
// onPostInitCompleteWithConnectionInfo, never comes).

package com.google.android.gms.common.internal;

import android.os.Bundle;

interface IGmsCallbacks {
    void onPostInitComplete(int statusCode, IBinder binder, in Bundle params);
    void onAccountValidationComplete(int statusCode, in Bundle params);
}
