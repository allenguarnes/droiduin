package android.transition;

public class AutoTransition extends android.transition.TransitionSet {
    public AutoTransition() {
        setOrdering(ORDERING_SEQUENTIAL);
        addTransition(new Fade(Fade.OUT)).addTransition(new ChangeBounds())
                .addTransition(new Fade(Fade.IN));
    }
    public AutoTransition(android.content.Context p0, android.util.AttributeSet p1) {
        super(p0, p1);
        setOrdering(ORDERING_SEQUENTIAL);
        addTransition(new Fade(Fade.OUT)).addTransition(new ChangeBounds())
                .addTransition(new Fade(Fade.IN));
    }
}
