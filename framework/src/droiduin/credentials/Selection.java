package droiduin.credentials;

import android.app.PendingIntent;
import android.app.slice.Slice;
import android.app.slice.SliceItem;
import android.credentials.Credential;
import android.service.credentials.Action;
import android.service.credentials.BeginCreateCredentialResponse;
import android.service.credentials.BeginGetCredentialResponse;
import android.service.credentials.CreateEntry;
import android.service.credentials.CredentialEntry;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/**
 * A provider's entries for one request, as Droiduin's selector shows them: AOSP's
 * CredentialSelector reads the entries' slices with androidx's {@code fromSlice} (the hints
 * below are androidx.credentials' {@code PasswordCredentialEntry}, {@code
 * PublicKeyCredentialEntry}, {@code CustomCredentialEntry}, {@code Action}, {@code
 * AuthenticationAction} and {@code CreateEntry} slice hints); providers that build slices
 * themselves get the generic {@code Slice.HINT_TITLE}/{@code HINT_SUMMARY} texts.
 * {@code RemoteEntry}s (another device's credentials) are left out.
 *
 * <p>The texts go into a file of the provider's own ({@link #write}: its cache dir's
 * {@code credential-selector/<token>}), which only the selector reads, outside the calling
 * app ({@code crate::consent::select_credential}): the app learns how many entries there are,
 * never what they say. One line per entry, after a {@code droiduin-credentials 1} line:
 * {@code <kind>\t<title>\t<subtitle>}, kind {@code credential}, {@code unlock},
 * {@code action} or {@code create}.
 */
final class Selection {
    private static final String TAG = "CredentialSelection";

    static final int CREDENTIAL = 0;
    static final int UNLOCK = 1;
    static final int ACTION = 2;
    static final int CREATE = 3;
    private static final String[] KINDS = {"credential", "unlock", "action", "create"};
    /** androidx's {@code PublicKeyCredential.TYPE_PUBLIC_KEY_CREDENTIAL}. */
    static final String TYPE_PUBLIC_KEY = "androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL";

    private static final String ENTRY = "androidx.credentials.provider.credentialEntry.";
    private static final String HINT_USER_NAME = ENTRY + "SLICE_HINT_USER_NAME";
    private static final String HINT_DISPLAY_NAME =
            ENTRY + "SLICE_HINT_CREDENTIAL_TYPE_DISPLAY_NAME";
    private static final String HINT_TYPE_DISPLAY_NAME = ENTRY + "SLICE_HINT_TYPE_DISPLAY_NAME";
    private static final String HINT_ACTION_TITLE =
            "androidx.credentials.provider.action.HINT_ACTION_TITLE";
    private static final String HINT_ACTION_SUBTEXT =
            "androidx.credentials.provider.action.HINT_ACTION_SUBTEXT";
    private static final String HINT_UNLOCK_TITLE =
            "androidx.credentials.provider.authenticationAction.SLICE_HINT_TITLE";
    private static final String HINT_ACCOUNT_NAME =
            "androidx.credentials.provider.createEntry.SLICE_HINT_USER_PROVIDER_ACCOUNT_NAME";
    private static final String HINT_NOTE = "androidx.credentials.provider.createEntry.SLICE_HINT_NOTE";
    /** The longest title or subtitle the selector gets. */
    private static final int MAX_TEXT = 120;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** One entry: what the selector shows, and what picking it starts. */
    static final class Entry {
        final int kind;
        final String title;
        final String subtitle;
        final PendingIntent intent;
        /** A credential entry's {@code BeginGetCredentialOption} id; else null. */
        final String optionId;
        /** A credential entry's credential type; else null. */
        final String type;

        Entry(int kind, String title, String subtitle, PendingIntent intent, String optionId,
                String type) {
            this.kind = kind;
            this.title = title;
            this.subtitle = subtitle;
            this.intent = intent;
            this.optionId = optionId;
            this.type = type;
        }
    }

    private Selection() {}

    /** A get response's entries: credentials, then unlocks, then actions. */
    static List<Entry> of(BeginGetCredentialResponse r, CharSequence provider) {
        ArrayList<Entry> out = new ArrayList<>();
        for (CredentialEntry e : r.getCredentialEntries()) {
            Slice s = e.getSlice();
            String title = text(s, HINT_USER_NAME, Slice.HINT_TITLE);
            String display = text(s, HINT_DISPLAY_NAME, Slice.HINT_SUMMARY);
            String type = text(s, HINT_TYPE_DISPLAY_NAME, null);
            if (type == null) {
                type = typeName(e.getType());
            }
            out.add(new Entry(CREDENTIAL, title != null ? title : type,
                    join(display, type, provider), action(s), e.getBeginGetCredentialOptionId(),
                    e.getType()));
        }
        for (Action a : r.getAuthenticationActions()) {
            Slice s = a.getSlice();
            String title = text(s, HINT_UNLOCK_TITLE, Slice.HINT_TITLE);
            out.add(new Entry(UNLOCK, title != null ? title : "Unlock " + provider,
                    String.valueOf(provider), action(s), null, null));
        }
        for (Action a : r.getActions()) {
            Slice s = a.getSlice();
            String title = text(s, HINT_ACTION_TITLE, Slice.HINT_TITLE);
            out.add(new Entry(ACTION, title != null ? title : String.valueOf(provider),
                    join(text(s, HINT_ACTION_SUBTEXT, Slice.HINT_SUMMARY), null, provider),
                    action(s), null, null));
        }
        return out;
    }

    /** A create response's entries. */
    static List<Entry> of(BeginCreateCredentialResponse r, CharSequence provider) {
        ArrayList<Entry> out = new ArrayList<>();
        for (CreateEntry e : r.getCreateEntries()) {
            Slice s = e.getSlice();
            String account = text(s, HINT_ACCOUNT_NAME, Slice.HINT_TITLE);
            out.add(new Entry(CREATE, account != null ? account : String.valueOf(provider),
                    join(text(s, HINT_NOTE, Slice.HINT_SUMMARY), null, provider), action(s),
                    null, null));
        }
        return out;
    }

    /** What the selector calls a credential type. */
    static String typeName(String type) {
        if (Credential.TYPE_PASSWORD_CREDENTIAL.equals(type)) {
            return "Password";
        }
        if (TYPE_PUBLIC_KEY.equals(type)) {
            return "Passkey";
        }
        return "Sign-in";
    }

    /**
     * Writes {@code entries} for the selector into {@code cacheDir}'s
     * {@code credential-selector}, under a new random name: that name (the token the app
     * passes on), or null when it can't be written.
     */
    static String write(File cacheDir, List<Entry> entries) {
        byte[] raw = new byte[16];
        RANDOM.nextBytes(raw);
        StringBuilder token = new StringBuilder(32);
        for (byte b : raw) {
            token.append(Character.forDigit((b >> 4) & 0xf, 16))
                    .append(Character.forDigit(b & 0xf, 16));
        }
        StringBuilder text = new StringBuilder("droiduin-credentials 1\n");
        for (Entry e : entries) {
            text.append(KINDS[e.kind]).append('\t').append(clean(e.title)).append('\t')
                    .append(clean(e.subtitle)).append('\n');
        }
        File dir = new File(cacheDir, "credential-selector");
        File file = new File(dir, token.toString());
        File tmp = new File(dir, token + ".tmp");
        try {
            Files.createDirectories(dir.toPath());
            Files.write(tmp.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Log.w(TAG, "The selector's entries could not be written: " + e);
            return null;
        }
        return token.toString();
    }

    /** Removes the file {@link #write} wrote under {@code token}. */
    static void delete(File cacheDir, String token) {
        if (token != null) {
            new File(new File(cacheDir, "credential-selector"), token).delete();
        }
    }

    /** The text of the slice's first item with hint {@code hint}, else {@code fallback}. */
    private static String text(Slice s, String hint, String fallback) {
        String found = null;
        for (SliceItem item : s.getItems()) {
            if (!SliceItem.FORMAT_TEXT.equals(item.getFormat()) || item.getText() == null) {
                continue;
            }
            if (item.hasHint(hint)) {
                return item.getText().toString();
            }
            if (found == null && fallback != null && item.hasHint(fallback)) {
                found = item.getText().toString();
            }
        }
        return found;
    }

    /** The slice's PendingIntent: its first action item's. */
    private static PendingIntent action(Slice s) {
        for (SliceItem item : s.getItems()) {
            if (SliceItem.FORMAT_ACTION.equals(item.getFormat())) {
                return item.getAction();
            }
        }
        return null;
    }

    private static String join(String a, String b, CharSequence provider) {
        StringBuilder out = new StringBuilder();
        for (Object part : new Object[] {a, b, provider}) {
            if (part != null && part.toString().length() > 0) {
                if (out.length() > 0) {
                    out.append(" · ");
                }
                out.append(part);
            }
        }
        return out.toString();
    }

    private static String clean(String s) {
        if (s == null) {
            return "";
        }
        String flat = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
        return flat.length() > MAX_TEXT ? flat.substring(0, MAX_TEXT) : flat;
    }
}
