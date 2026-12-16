import android.app.Application;

/**
 * Application keeps OnProvideAssistDataListeners as AOSP does (Signal registers one in
 * onCreate); unregistering an unknown listener is a no-op.
 */
public class AssistDataListenerTest {
    public static void main(String[] args) {
        Application app = new Application();
        Application.OnProvideAssistDataListener l = (activity, data) -> { };
        app.registerOnProvideAssistDataListener(l);
        app.unregisterOnProvideAssistDataListener(l);
        app.unregisterOnProvideAssistDataListener(l);
        System.out.println("ok assist data listener");
    }
}
