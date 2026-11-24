import android.provider.Settings;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Settings.Secure.ANDROID_ID is never null (Spotify stores it in a protobuf field without a
 * null check and crashes serializing it): 16 lowercase hex digits, the same on every read
 * and through the deprecated System key, and kept in the app's data dir.
 */
public class AndroidIdTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        Path dataDir = Files.createTempDirectory("androidid");
        droiduin.settings.SystemSettings.init("com.example.id", dataDir.toFile());
        String id = Settings.Secure.getString(null, Settings.Secure.ANDROID_ID);
        check(id != null && id.matches("[0-9a-f]{16}"), "format: " + id);
        check(id.equals(Settings.Secure.getString(null, Settings.Secure.ANDROID_ID)), "stable");
        check(id.equals(Settings.System.getString(null, Settings.System.ANDROID_ID)),
                "System key");
        check(id.equals(Files.readString(dataDir.resolve(".droiduin_android_id"))), "stored");
        check(Settings.Global.getString(null, "android_id") == null, "not in Global");
        Files.delete(dataDir.resolve(".droiduin_android_id"));
        Files.delete(dataDir);
        System.out.println("ok AndroidIdTest");
    }
}
