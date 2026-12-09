package com.example.credentials.provider;

import android.app.PendingIntent;
import android.app.slice.Slice;
import android.app.slice.SliceSpec;
import android.content.Intent;
import android.credentials.ClearCredentialStateException;
import android.credentials.CreateCredentialException;
import android.credentials.GetCredentialException;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.OutcomeReceiver;
import android.service.credentials.Action;
import android.service.credentials.BeginCreateCredentialRequest;
import android.service.credentials.BeginCreateCredentialResponse;
import android.service.credentials.BeginGetCredentialOption;
import android.service.credentials.BeginGetCredentialRequest;
import android.service.credentials.BeginGetCredentialResponse;
import android.service.credentials.CallingAppInfo;
import android.service.credentials.ClearCredentialStateRequest;
import android.service.credentials.CreateEntry;
import android.service.credentials.CredentialEntry;
import android.service.credentials.CredentialProviderService;
import android.util.Log;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The fixture provider: alice's and bob's passwords (bob's entry opens its unlock screen), a
 * passkey for alice@example, an "Unlock Fixture Keys" action (whose activity answers with
 * carol), and a passkey create entry. Logs what it is asked, with the caller's package and
 * signing certificate digest.
 */
public class KeysService extends CredentialProviderService {
    static final String TAG = "Keys";
    static final String TYPE_PASSWORD = "android.credentials.TYPE_PASSWORD_CREDENTIAL";
    static final String TYPE_PASSKEY = "androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL";
    private static final String ENTRY = "androidx.credentials.provider.credentialEntry.";
    private static int sRequest;

    @Override
    public void onBeginGetCredential(BeginGetCredentialRequest request,
            CancellationSignal cancel,
            OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException> callback) {
        if (Vault.asked(request)) {
            Log.d(TAG, "begin get for the vault, " + (Vault.sUnlocked ? "unlocked" : "locked"));
            callback.onResult(Vault.answer(this, request));
            // As Bitwarden: a cancelled request is answered again, with an error.
            cancel.setOnCancelListener(() -> callback.onError(new GetCredentialException(
                    GetCredentialException.TYPE_USER_CANCELED)));
            return;
        }
        List<String> types = new ArrayList<>();
        BeginGetCredentialResponse.Builder b = new BeginGetCredentialResponse.Builder();
        for (BeginGetCredentialOption o : request.getBeginGetCredentialOptions()) {
            types.add(o.getType());
            if (TYPE_PASSWORD.equals(o.getType())) {
                b.addCredentialEntry(entry(o, "alice", "Password", "password", null));
                b.addCredentialEntry(entry(o, "bob", "Password", "locked", null));
            } else if (TYPE_PASSKEY.equals(o.getType())) {
                // Shown with the request's challenge, which tells the requests apart.
                String json = o.getCandidateQueryData()
                        .getString("androidx.credentials.BUNDLE_KEY_REQUEST_JSON", "");
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("\"challenge\":\"([^\"]*)\"").matcher(json);
                CredentialEntry e = entry(o, "alice@example", "Passkey", "passkey",
                        m.find() ? m.group(1) : null);
                b.addCredentialEntry(e);
            }
        }
        b.addAuthenticationAction(new Action(new Slice.Builder(Uri.EMPTY,
                new SliceSpec("AuthenticationAction", 0))
                .addText("Unlock Fixture Keys", null, Collections.singletonList(
                        "androidx.credentials.provider.authenticationAction.SLICE_HINT_TITLE"))
                .addAction(intent("unlock"), new Slice.Builder(Uri.EMPTY,
                        new SliceSpec("AuthenticationAction", 0)).build(), null)
                .build()));
        Log.d(TAG, "begin get from " + caller(request.getCallingAppInfo()) + " options " + types);
        callback.onResult(b.build());
    }

    @Override
    public void onBeginCreateCredential(BeginCreateCredentialRequest request,
            CancellationSignal cancel,
            OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException> callback) {
        Log.d(TAG, "begin create " + request.getType() + " from "
                + caller(request.getCallingAppInfo()));
        Slice slice = new Slice.Builder(Uri.EMPTY, new SliceSpec("CreateEntry", 1))
                .addText("alice@example", null, Collections.singletonList(
                        "androidx.credentials.provider.createEntry.SLICE_HINT_USER_PROVIDER_ACCOUNT_NAME"))
                .addAction(intent("create"), new Slice.Builder(Uri.EMPTY,
                        new SliceSpec("CreateEntry", 1)).build(), null)
                .build();
        callback.onResult(new BeginCreateCredentialResponse.Builder()
                .addCreateEntry(new CreateEntry(slice)).build());
    }

    @Override
    public void onClearCredentialState(ClearCredentialStateRequest request,
            CancellationSignal cancel,
            OutcomeReceiver<Void, ClearCredentialStateException> callback) {
        Log.d(TAG, "clear from " + caller(request.getCallingAppInfo()));
        callback.onResult(null);
    }

    /** A credential entry as androidx's PasswordCredentialEntry/PublicKeyCredentialEntry. */
    CredentialEntry entry(BeginGetCredentialOption o, String user, String typeName,
            String mode, String displayName) {
        Slice.Builder s = new Slice.Builder(Uri.EMPTY, new SliceSpec(o.getType(), 1));
        if (displayName != null) {
            s.addText(displayName, null, Collections.singletonList(
                    ENTRY + "SLICE_HINT_CREDENTIAL_TYPE_DISPLAY_NAME"));
        }
        Slice slice = s
                .addText(typeName, null,
                        Collections.singletonList(ENTRY + "SLICE_HINT_TYPE_DISPLAY_NAME"))
                .addText(user, null, Collections.singletonList(ENTRY + "SLICE_HINT_USER_NAME"))
                .addText(o.getId(), null, Collections.singletonList(ENTRY + "SLICE_HINT_OPTION_ID"))
                .addAction(intent(mode), new Slice.Builder(Uri.EMPTY,
                        new SliceSpec(o.getType(), 1)).addHints(Collections.singletonList(
                                ENTRY + "SLICE_HINT_PENDING_INTENT")).build(), null)
                .build();
        return new CredentialEntry(o, slice);
    }

    PendingIntent intent(String mode) {
        Class<?> activity = "locked".equals(mode) ? UiEntryActivity.class : EntryActivity.class;
        return PendingIntent.getActivity(this, ++sRequest,
                new Intent(this, activity).putExtra("mode", mode),
                PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** "<package> sha256 <digest of its first signer>". */
    static String caller(CallingAppInfo info) {
        if (info == null) {
            return "nobody";
        }
        String digest = "none";
        try {
            android.content.pm.Signature[] signers =
                    info.getSigningInfo().getApkContentsSigners();
            if (signers != null && signers.length > 0) {
                byte[] d = MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray());
                StringBuilder hex = new StringBuilder();
                for (byte x : d) {
                    hex.append(String.format("%02X", x));
                }
                digest = hex.toString();
            }
        } catch (Exception e) {
            digest = "error " + e;
        }
        return info.getPackageName() + " sha256 " + digest + " origin " + info.getOrigin();
    }
}
