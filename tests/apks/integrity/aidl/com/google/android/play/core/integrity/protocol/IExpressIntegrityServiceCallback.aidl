/*
 * Derived from microG GmsCore vending-app/src/main/aidl/com/google/android/play/core/integrity/protocol/IExpressIntegrityServiceCallback.aidl @ v0.3.18.252432
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.play.core.integrity.protocol;

interface IExpressIntegrityServiceCallback {
    void onWarmUpExpressIntegrityToken(in Bundle bundle) = 1;
    void onRequestExpressIntegrityToken(in Bundle bundle) = 2;
    void onRequestIntegrityToken(in Bundle bundle) = 3;
}
