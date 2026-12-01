package droiduin.display;

import android.graphics.Bitmap;
import android.view.PointerIcon;

import droiduin.view.ViewRoot;

/**
 * The pointer's cursor (Rust {@code display/cursor.rs}): shows the {@link PointerIcon} the
 * views under the hovering pointer resolved (AOSP ViewRootImpl updatePointerIcon). A system
 * icon is sent as its type, which the display maps to a cursor shape; a bitmap icon is sent
 * as its pixels and hot spot. The cursor belongs to the seat, so the latest window to ask
 * wins; only changes are sent. Main thread only; without a display nothing happens.
 */
public final class Cursor {
    /** The icon last sent; null for the default arrow. */
    private static PointerIcon sShown;

    private Cursor() {}

    /** Shows {@code icon} (null: the default arrow) for the pointer over {@code root}. */
    public static void show(ViewRoot root, PointerIcon icon) {
        if (java.util.Objects.equals(icon, sShown)) {
            return;
        }
        final int window = Bridge.windowIdOf(root);
        if (window < 0) {
            return;
        }
        sShown = icon;
        final Bitmap bitmap = icon != null ? icon.getBitmap() : null;
        if (bitmap == null) {
            Bridge.setCursor(icon != null ? icon.getType() : PointerIcon.TYPE_ARROW);
            return;
        }
        final int w = bitmap.getWidth();
        final int h = bitmap.getHeight();
        final int[] argb = new int[w * h];
        bitmap.readPixels(argb, 0, w, 0, 0, w, h);
        Bridge.setCursorImage(window, argb, w, h, Math.round(icon.getHotSpotX()),
                Math.round(icon.getHotSpotY()));
    }
}
