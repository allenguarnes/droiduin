import android.app.GameManager;
import android.app.GameState;
import android.companion.virtual.VirtualDeviceManager;
import android.content.ComponentName;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.hardware.fingerprint.FingerprintManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.media.session.MediaSessionManager;
import android.os.DropBoxManager;
import android.os.Parcel;
import android.view.textservice.SpellCheckerSession;
import android.view.textservice.SpellCheckerSession.SpellCheckerSessionListener;
import android.view.textservice.SpellCheckerSession.SpellCheckerSessionParams;
import android.view.textservice.SentenceSuggestionsInfo;
import android.view.textservice.SuggestionsInfo;
import android.view.textservice.TextServicesManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.Locale;
import java.util.zip.GZIPOutputStream;

/**
 * System services Android has on every phone, answered as AOSP's services answer an ordinary
 * app on a device without the hardware or role behind them: media sessions (no
 * MEDIA_CONTENT_CONTROL), drop box (no READ_LOGS), screen capture (no consent token), spell
 * checking (no spell checker), virtual devices (none), game mode, and fingerprint (none).
 */
public class PhoneServicesTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static String thrown(Runnable r) {
        try {
            r.run();
            return "none";
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    /** An app context: its package, target and category, and no permission granted. */
    static ContextWrapper app(int targetSdk, int category) {
        ApplicationInfo info = new ApplicationInfo();
        info.targetSdkVersion = targetSdk;
        info.category = category;
        return new ContextWrapper(null) {
            @Override
            public String getPackageName() {
                return "com.example";
            }

            @Override
            public ApplicationInfo getApplicationInfo() {
                return info;
            }

            @Override
            public void enforceCallingOrSelfPermission(String permission, String message) {
                throw new SecurityException(message + ": no " + permission);
            }
        };
    }

    public static void main(String[] args) throws Exception {
        ContextWrapper app = app(35, ApplicationInfo.CATEGORY_UNDEFINED);

        MediaSessionManager sessions = MediaSessionManager.create(app);
        check(thrown(() -> sessions.getActiveSessions(null)).equals("SecurityException"),
                "sessions need media control");
        check(thrown(() -> sessions.getActiveSessions(new ComponentName("other", "L")))
                .equals("SecurityException"), "another app's listener");
        check(thrown(() -> sessions.addOnActiveSessionsChangedListener(null, null))
                .equals("NullPointerException"), "listener checked first");
        check(thrown(() -> sessions.addOnActiveSessionsChangedListener(c -> { }, null))
                .equals("SecurityException"), "listening needs media control");
        check(thrown(sessions::getMediaKeyEventSession).equals("SecurityException"),
                "media key session");
        check(sessions.getSession2Tokens().isEmpty(), "no session2 tokens");

        DropBoxManager dropBox = DropBoxManager.create(app);
        dropBox.addText("tag", "text");
        check(dropBox.isTagEnabled("tag"), "tags enabled");
        check(thrown(() -> dropBox.addData("tag", null, 0)).equals("NullPointerException"),
                "data checked");
        check(thrown(() -> dropBox.getNextEntry(null, 0)).equals("SecurityException"),
                "reading needs READ_LOGS");
        check(DropBoxManager.create(app(27, -1)).getNextEntry(null, 0) == null,
                "before P a refused read is null");
        try {
            dropBox.addFile("tag", new File("/nonexistent/droiduin"), 0);
            check(false, "missing file added");
        } catch (java.io.FileNotFoundException expected) {
        }
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(gz)) {
            out.write("zipped".getBytes());
        }
        DropBoxManager.Entry entry = new DropBoxManager.Entry("t", 7, gz.toByteArray(),
                DropBoxManager.IS_TEXT | DropBoxManager.IS_GZIPPED);
        Parcel p = Parcel.obtain();
        entry.writeToParcel(p, 0);
        p.setDataPosition(0);
        DropBoxManager.Entry back = DropBoxManager.Entry.CREATOR.createFromParcel(p);
        // As AOSP, getInputStream decompresses (getText of an in-memory entry does not).
        String unzipped = new String(back.getInputStream().readAllBytes());
        check(back.getTag().equals("t") && back.getTimeMillis() == 7
                && back.getFlags() == DropBoxManager.IS_TEXT && unzipped.equals("zipped"),
                "entry " + unzipped);
        check(new DropBoxManager.Entry("t", 1, "abc").getText(2).equals("ab"), "text cut");
        check(thrown(() -> new DropBoxManager.Entry("t", 1, (byte[]) null, 0))
                .equals("IllegalArgumentException"), "empty needs IS_EMPTY");

        MediaProjectionManager projections = MediaProjectionManager.get();
        Intent consent = projections.createScreenCaptureIntent(
                MediaProjectionConfig.createConfigForUserChoice());
        check(consent.getComponent().flattenToShortString().equals("com.android.systemui/"
                + ".mediaprojection.permission.MediaProjectionPermissionActivity"),
                "consent " + consent.getComponent());
        check(projections.getMediaProjection(android.app.Activity.RESULT_OK, consent) == null,
                "no projection token");
        p = Parcel.obtain();
        MediaProjectionConfig display = MediaProjectionConfig.createConfigForDefaultDisplay();
        display.writeToParcel(p, 0);
        p.setDataPosition(0);
        check(MediaProjectionConfig.CREATOR.createFromParcel(p).equals(display)
                && !display.equals(MediaProjectionConfig.createConfigForUserChoice()),
                "config parcel");

        TextServicesManager text = TextServicesManager.get();
        SpellCheckerSessionListener listener = new SpellCheckerSessionListener() {
            @Override
            public void onGetSuggestions(SuggestionsInfo[] results) {
            }

            @Override
            public void onGetSentenceSuggestions(SentenceSuggestionsInfo[] results) {
            }
        };
        check(text.isSpellCheckerEnabled() && text.getCurrentSpellCheckerInfo() == null
                && text.getEnabledSpellCheckerInfos().isEmpty(), "no spell checker");
        check(text.newSpellCheckerSession(null, Locale.US, listener, true) == null,
                "no session");
        check(thrown(() -> text.newSpellCheckerSession(null, null, listener, false))
                .equals("IllegalArgumentException"), "locale needed without settings");
        SpellCheckerSessionParams params = new SpellCheckerSessionParams.Builder()
                .setLocale(Locale.FRANCE).setSupportedAttributes(3).build();
        check(params.getLocale() == Locale.FRANCE && params.getSupportedAttributes() == 3
                && !params.shouldReferToSpellCheckerLanguageSettings()
                && params.getExtras().isEmpty(), "params");
        check(text.newSpellCheckerSession(params, Runnable::run, listener) == null,
                "no session from params");
        check(thrown(() -> new SpellCheckerSessionParams.Builder().build())
                .equals("IllegalArgumentException"), "params need a locale");

        VirtualDeviceManager devices = VirtualDeviceManager.get();
        check(devices.getVirtualDevices().isEmpty() && devices.getVirtualDevice(1) == null,
                "no virtual devices");
        check(thrown(() -> devices.registerVirtualDeviceListener(Runnable::run, null))
                .equals("NullPointerException"), "listener checked");

        check(GameManager.create(app).getGameMode() == GameManager.GAME_MODE_UNSUPPORTED,
                "not a game");
        check(GameManager.create(app(35, ApplicationInfo.CATEGORY_GAME)).getGameMode()
                == GameManager.GAME_MODE_STANDARD, "a game");
        // Unity sets one through JNI at start; a throw there left its JNI calls failing, so
        // il2cpp got no files dir and showed "Not enough storage space".
        GameState state = new GameState(true, GameState.MODE_CONTENT);
        GameManager.create(app).setGameState(state);
        p = Parcel.obtain();
        new GameState(false, GameState.MODE_GAMEPLAY_INTERRUPTIBLE, 3, 2).writeToParcel(p, 0);
        p.setDataPosition(0);
        GameState parceled = GameState.CREATOR.createFromParcel(p);
        check(state.isLoading() && state.getLabel() == -1 && state.getQuality() == -1
                && !parceled.isLoading()
                && parceled.getMode() == GameState.MODE_GAMEPLAY_INTERRUPTIBLE
                && parceled.getLabel() == 3 && parceled.getQuality() == 2, "game state");

        check(FingerprintManager.forTarget(26) == null, "no fingerprint from O");
        FingerprintManager legacy = FingerprintManager.forTarget(25);
        check(!legacy.isHardwareDetected() && !legacy.hasEnrolledFingerprints(),
                "legacy fingerprint has no hardware");
        System.out.println("ok phone services");
    }
}
