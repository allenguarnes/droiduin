import android.content.pm.ApplicationInfo;
import java.util.ArrayList;
import java.util.List;

/**
 * ApplicationInfo.dump prints AOSP's lines. TrustKit 1.1.x (Termius) reads the
 * networkSecurityConfigRes line of dump(printer, "") to check the manifest names its policy,
 * and refuses to start without it.
 */
public class ApplicationInfoDumpTest {
    public static void main(String[] args) {
        ApplicationInfo info = new ApplicationInfo();
        info.packageName = "com.example";
        info.networkSecurityConfigRes = 0x7f150004;
        List<String> lines = new ArrayList<>();
        info.dump(lines::add, "");
        // TrustKit's parse: a line starting with the key, hex after it.
        String key = "networkSecurityConfigRes=0x";
        int res = -1;
        for (String x : lines) {
            if (res == -1 && x.contains(key)) {
                res = Integer.parseInt(x.substring(key.length()), 16);
            }
        }
        if (res != 0x7f150004) {
            throw new AssertionError("networkSecurityConfigRes from dump: " + res + " in " + lines);
        }
        if (!lines.contains("packageName=com.example")) {
            throw new AssertionError("dumpFront: " + lines);
        }
        lines.clear();
        info.networkSecurityConfigRes = 0;
        info.dump(lines::add, "  ");
        for (String x : lines) {
            if (x.contains(key) || !x.startsWith("  ")) {
                throw new AssertionError("dump without a config: " + lines);
            }
        }
        System.out.println("ok application info dump");
    }
}
