package android.window;

/**
 * The view of a starting window's splash screen, handed to
 * {@link SplashScreen.OnExitAnimationListener}. No splash screen is drawn here (activities show
 * their content at once, see {@code Activity.getSplashScreen}), so the framework never makes
 * one; the members behave as AOSP's for a splash screen without an icon animation.
 */
public final class SplashScreenView extends android.widget.FrameLayout {
    private final android.view.View mIconView;
    private final java.time.Instant mIconAnimationStart;
    private final java.time.Duration mIconAnimationDuration;

    SplashScreenView(android.content.Context context, android.view.View iconView,
            java.time.Instant iconAnimationStart, java.time.Duration iconAnimationDuration) {
        super(context);
        mIconView = iconView;
        mIconAnimationStart = iconAnimationStart;
        mIconAnimationDuration = iconAnimationDuration;
        if (iconView != null) {
            addView(iconView);
        }
    }

    /** When the icon started animating; null when it does not animate. */
    public java.time.Instant getIconAnimationStart() {
        return mIconAnimationStart;
    }

    /** How long the icon animates; null when it does not animate. */
    public java.time.Duration getIconAnimationDuration() {
        return mIconAnimationDuration;
    }

    /** The center icon, or null when the splash screen has none. */
    public android.view.View getIconView() {
        return mIconView;
    }

    /** Removes the splash screen from its window, ending the exit animation. */
    public void remove() {
        setVisibility(GONE);
        if (getParent() instanceof android.view.ViewGroup parent) {
            parent.removeView(this);
        }
    }
}
