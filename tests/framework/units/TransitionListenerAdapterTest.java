import android.transition.Fade;
import android.transition.Transition;
import android.transition.TransitionListenerAdapter;

/**
 * {@link TransitionListenerAdapter}'s five callbacks do nothing: Chrome's address bar overrides
 * only some of them.
 */
public class TransitionListenerAdapterTest {
    public static void main(String[] args) throws Exception {
        Transition transition = new Fade();
        Transition.TransitionListener listener = new TransitionListenerAdapter() {};
        listener.onTransitionStart(transition);
        listener.onTransitionPause(transition);
        listener.onTransitionResume(transition);
        listener.onTransitionCancel(transition);
        listener.onTransitionEnd(transition);
        System.out.println("ok: transition listener adapter");
    }
}
