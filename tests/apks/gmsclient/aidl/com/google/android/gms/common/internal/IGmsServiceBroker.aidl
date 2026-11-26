/*
 * SPDX-FileCopyrightText: 2015, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
// Reproduced from microG GmsCore v0.3.18.252432,
// play-services-basement/src/main/aidl/com/google/android/gms/common/internal/IGmsServiceBroker.aidl:
// only the call this test makes, at its transaction code.

package com.google.android.gms.common.internal;

import com.google.android.gms.common.internal.GetServiceRequest;
import com.google.android.gms.common.internal.IGmsCallbacks;

interface IGmsServiceBroker {
    void getService(IGmsCallbacks callback, in GetServiceRequest request) = 45;
}
