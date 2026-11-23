package android.view;

/**
 * The circular reveal. AOSP clips the view's render node to the growing circle; here the
 * view clips to its outline, which the animator makes that circle while it runs, and the
 * view's own outline provider and outline clipping come back when it ends or is cancelled.
 * While it runs, the view's elevation shadow follows the circle too.
 */
public final class ViewAnimationUtils {
    ViewAnimationUtils() {
    }

    public static android.animation.Animator createCircularReveal(android.view.View p0, int p1, int p2, float p3, float p4) {
        final View view = p0;
        final int cx = p1;
        final int cy = p2;
        final float[] radius = {p3};
        final ViewOutlineProvider circle = new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline outline) {
                final float r = Math.max(0, radius[0]);
                outline.setRoundRect(Math.round(cx - r), Math.round(cy - r), Math.round(cx + r),
                        Math.round(cy + r), r);
            }
        };
        final android.animation.ValueAnimator anim =
                android.animation.ValueAnimator.ofFloat(p3, p4);
        anim.addUpdateListener(a -> {
            radius[0] = (Float) a.getAnimatedValue();
            view.invalidateOutline();
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            private ViewOutlineProvider mProvider;
            private boolean mClip;
            private boolean mRunning;

            @Override
            public void onAnimationStart(android.animation.Animator a) {
                mProvider = view.getOutlineProvider();
                mClip = view.getClipToOutline();
                mRunning = true;
                view.setOutlineProvider(circle);
                view.setClipToOutline(true);
            }

            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                if (mRunning) {
                    mRunning = false;
                    view.setOutlineProvider(mProvider);
                    view.setClipToOutline(mClip);
                }
            }
        });
        return anim;
    }
}
