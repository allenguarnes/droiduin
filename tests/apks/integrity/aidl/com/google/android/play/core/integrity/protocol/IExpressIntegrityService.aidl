/*
 * Derived from microG GmsCore vending-app/src/main/aidl/com/google/android/play/core/integrity/protocol/IExpressIntegrityService.aidl @ v0.3.18.252432
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 *
 * Trimmed for the client of tests/framework/play-integrity.sh, which never calls
 * requestAndShowDialog: its import of IRequestDialogCallback and that transaction are
 * dropped, and the wire codes of the two kept transactions are unchanged (= 1, = 2).
 */

package com.google.android.play.core.integrity.protocol;

import com.google.android.play.core.integrity.protocol.IExpressIntegrityServiceCallback;

interface IExpressIntegrityService {
    void warmUpIntegrityToken(in Bundle bundle, in IExpressIntegrityServiceCallback callback) = 1;
    void requestExpressIntegrityToken(in Bundle bundle, in IExpressIntegrityServiceCallback callback) = 2;
}
