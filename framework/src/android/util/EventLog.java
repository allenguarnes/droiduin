package android.util;

/**
 * Android's event log. Droiduin has no event log buffer (logd's {@code events}): events written
 * are dropped, as on a device whose event buffer is off, and the write calls return 0 bytes
 * written. Reading events and the tag names they use (from {@code /system/etc/event-log-tags})
 * are not available.
 */
public class EventLog {
    EventLog() {
    }
    public static int getTagCode(String p0) {
        throw new droiduin.NotImplemented("android.util.EventLog#getTagCode(java.lang.String)");
    }
    public static String getTagName(int p0) {
        throw new droiduin.NotImplemented("android.util.EventLog#getTagName(int)");
    }
    public static void readEvents(int[] p0, java.util.Collection<android.util.EventLog.Event> p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.util.EventLog#readEvents(int[],java.util.Collection)");
    }
    public static int writeEvent(int p0, int p1) {
        return 0;
    }
    public static int writeEvent(int p0, long p1) {
        return 0;
    }
    public static int writeEvent(int p0, float p1) {
        return 0;
    }
    public static int writeEvent(int p0, String p1) {
        return 0;
    }
    public static int writeEvent(int p0, java.lang.Object... p1) {
        return 0;
    }
    public static final class Event {
        Event() {
        }
        public Object getData() {
            throw new droiduin.NotImplemented("android.util.EventLog.Event#getData()");
        }
        public int getProcessId() {
            throw new droiduin.NotImplemented("android.util.EventLog.Event#getProcessId()");
        }
        public int getTag() {
            throw new droiduin.NotImplemented("android.util.EventLog.Event#getTag()");
        }
        public int getThreadId() {
            throw new droiduin.NotImplemented("android.util.EventLog.Event#getThreadId()");
        }
        public long getTimeNanos() {
            throw new droiduin.NotImplemented("android.util.EventLog.Event#getTimeNanos()");
        }
    }
}
