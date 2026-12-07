package com.example.credentials.provider;

import android.app.PendingIntent;
import android.app.slice.Slice;
import android.app.slice.SliceSpec;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.service.credentials.Action;
import android.service.credentials.BeginGetCredentialOption;
import android.service.credentials.BeginGetCredentialRequest;
import android.service.credentials.BeginGetCredentialResponse;

import java.util.Collections;

/**
 * A locked vault, as a password manager's (Bitwarden's): requests for {@link #RP} get only
 * an "Unlock vault" action until the vault is unlocked, which lasts as long as this process
 * (the key is in memory only). Every entry opens {@link TrampolineActivity}, which keeps the
 * request here and hands over to {@link VaultActivity}.
 */
final class Vault {
    static final String RP = "vault.example";
    private static final String ENTRY = "androidx.credentials.provider.credentialEntry.";
    private static final String UNLOCK =
            "androidx.credentials.provider.authenticationAction.SLICE_HINT_TITLE";

    static boolean sUnlocked;
    /** The intent the system started the trampoline with, for the vault's own activity. */
    static Intent sPending;
    private static int sRequest = 1000;

    private Vault() {}

    /** Whether {@code request} is for the vault's site. */
    static boolean asked(BeginGetCredentialRequest request) {
        for (BeginGetCredentialOption o : request.getBeginGetCredentialOptions()) {
            if (o.getCandidateQueryData()
                    .getString("androidx.credentials.BUNDLE_KEY_REQUEST_JSON", "").contains(RP)) {
                return true;
            }
        }
        return false;
    }

    /** The unlock action while locked, else the vault's passkey and one that fails. */
    static BeginGetCredentialResponse answer(Context context, BeginGetCredentialRequest request) {
        BeginGetCredentialResponse.Builder b = new BeginGetCredentialResponse.Builder();
        if (!sUnlocked) {
            SliceSpec spec = new SliceSpec("AuthenticationAction", 0);
            return b.addAuthenticationAction(new Action(new Slice.Builder(Uri.EMPTY, spec)
                    .addText("Unlock vault", null, Collections.singletonList(UNLOCK))
                    .addAction(intent(context, "unlock"),
                            new Slice.Builder(Uri.EMPTY, spec).build(), null)
                    .build())).build();
        }
        for (BeginGetCredentialOption o : request.getBeginGetCredentialOptions()) {
            if (KeysService.TYPE_PASSKEY.equals(o.getType())) {
                b.addCredentialEntry(entry(context, o, "vault@example", "passkey"));
                b.addCredentialEntry(entry(context, o, "broken@example", "error"));
            }
        }
        return b.build();
    }

    private static android.service.credentials.CredentialEntry entry(Context context,
            BeginGetCredentialOption o, String user, String mode) {
        SliceSpec spec = new SliceSpec(o.getType(), 1);
        return new android.service.credentials.CredentialEntry(o,
                new Slice.Builder(Uri.EMPTY, spec)
                        .addText("Passkey", null,
                                Collections.singletonList(ENTRY + "SLICE_HINT_TYPE_DISPLAY_NAME"))
                        .addText(user, null,
                                Collections.singletonList(ENTRY + "SLICE_HINT_USER_NAME"))
                        .addText(o.getId(), null,
                                Collections.singletonList(ENTRY + "SLICE_HINT_OPTION_ID"))
                        .addAction(intent(context, mode), new Slice.Builder(Uri.EMPTY, spec)
                                .addHints(Collections.singletonList(
                                        ENTRY + "SLICE_HINT_PENDING_INTENT")).build(), null)
                        .build());
    }

    private static PendingIntent intent(Context context, String mode) {
        return PendingIntent.getActivity(context, ++sRequest,
                new Intent(context, TrampolineActivity.class).putExtra("mode", mode),
                PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
