import android.app.ActivityManager;
import android.os.Debug;

/**
 * ActivityManager.getProcessMemoryInfo (YouTube, Reddit, Maps): one MemoryInfo per pid, a
 * process other than this one empty, as Android answers an app for processes it may not see.
 * This process's own needs the runtime's natives (Debug.getMemoryInfo).
 */
public class ProcessMemoryInfoTest {
    public static void main(String[] args) {
        Debug.MemoryInfo[] infos = ActivityManager.create(null).getProcessMemoryInfo(
                new int[] {-1, -2});
        if (infos.length != 2 || infos[0] == null || infos[1].getTotalPss() != 0) {
            throw new AssertionError("getProcessMemoryInfo: " + java.util.Arrays.toString(infos));
        }
        System.out.println("ok ProcessMemoryInfoTest");
    }
}
