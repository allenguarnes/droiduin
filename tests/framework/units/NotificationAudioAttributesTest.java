import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.media.AudioAttributes;

/**
 * Notification.AUDIO_ATTRIBUTES_DEFAULT, Notification.audioAttributes and
 * NotificationChannel.getAudioAttributes() default to SONIFICATION / USAGE_NOTIFICATION as in AOSP
 * (Messenger reads AUDIO_ATTRIBUTES_DEFAULT on post-login channel setup).
 */
public class NotificationAudioAttributesTest {
    public static void main(String[] args) {
        AudioAttributes def = Notification.AUDIO_ATTRIBUTES_DEFAULT;
        if (def == null) {
            throw new AssertionError("Notification.AUDIO_ATTRIBUTES_DEFAULT must not be null");
        }
        if (def.getContentType() != AudioAttributes.CONTENT_TYPE_SONIFICATION) {
            throw new AssertionError("expected CONTENT_TYPE_SONIFICATION, got " + def.getContentType());
        }
        if (def.getUsage() != AudioAttributes.USAGE_NOTIFICATION) {
            throw new AssertionError("expected USAGE_NOTIFICATION, got " + def.getUsage());
        }
        Notification n = new Notification();
        if (!def.equals(n.audioAttributes)) {
            throw new AssertionError("Notification.audioAttributes should default to AUDIO_ATTRIBUTES_DEFAULT");
        }
        NotificationChannel ch = new NotificationChannel("msg", "Messages",
                NotificationManager.IMPORTANCE_DEFAULT);
        if (!def.equals(ch.getAudioAttributes())) {
            throw new AssertionError("NotificationChannel.getAudioAttributes() should default to AUDIO_ATTRIBUTES_DEFAULT");
        }
        System.out.println("ok notification audio attributes");
    }
}
