package android.graphics.drawable;

import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.util.AttributeSet;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;

/**
 * {@code <adaptive-icon>}: a background and a foreground layer (plus an optional monochrome
 * one, not drawn), each designed on a 108dp canvas of which the central 72dp show, cut to the
 * icon mask.
 *
 * <p>The drawable's bounds are that visible 72dp viewport: the layers are drawn over the bounds
 * grown by {@link #getExtraInsetFraction()} on each side (so 108/72 of their size), then clipped
 * to {@link #getIconMask()}. The mask is Droiduin's desktop shape, a rounded square with a
 * corner radius of a quarter of its side, rather than the device-configured
 * {@code config_icon_mask} path.
 */
public class AdaptiveIconDrawable extends Drawable implements Drawable.Callback {
    /** Layer overflow on each side, as a fraction of the visible size (18dp of 72dp). */
    private static final float EXTRA_INSET_PERCENTAGE = 1 / 4f;
    /** Visible part of a layer's side: 72dp of 108dp. */
    private static final float VIEWPORT_SCALE = 1 / (1 + 2 * EXTRA_INSET_PERCENTAGE);
    /** Mask corner radius as a fraction of the mask's side. */
    private static final float MASK_CORNER = 1 / 4f;
    private static final int[] LAYER_ATTRS = {android.R.attr.drawable};

    private Drawable mBackground;
    private Drawable mForeground;
    private Drawable mMonochrome;
    private final Path mMask = new Path();
    private final Rect mLayerBounds = new Rect();
    private int mAlpha = 255;
    private int mOpacityOverride = PixelFormat.UNKNOWN;

    /** For inflation. */
    AdaptiveIconDrawable() {}

    public AdaptiveIconDrawable(Drawable backgroundDrawable, Drawable foregroundDrawable) {
        this(backgroundDrawable, foregroundDrawable, null);
    }

    public AdaptiveIconDrawable(Drawable backgroundDrawable, Drawable foregroundDrawable,
            Drawable monochromeDrawable) {
        mBackground = adopt(backgroundDrawable);
        mForeground = adopt(foregroundDrawable);
        mMonochrome = adopt(monochromeDrawable);
    }

    private Drawable adopt(Drawable layer) {
        if (layer != null) {
            layer.setCallback(this);
        }
        return layer;
    }

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        super.inflate(r, parser, attrs, theme);
        final int innerDepth = parser.getDepth() + 1;
        int type;
        int depth;
        while ((type = parser.next()) != XmlPullParser.END_DOCUMENT
                && ((depth = parser.getDepth()) >= innerDepth
                        || type != XmlPullParser.END_TAG)) {
            if (type != XmlPullParser.START_TAG || depth > innerDepth) {
                continue;
            }
            final String name = parser.getName();
            if (!name.equals("background") && !name.equals("foreground")
                    && !name.equals("monochrome")) {
                continue;
            }
            final TypedArray a = obtainAttributes(r, theme, attrs, LAYER_ATTRS);
            Drawable layer = a.getDrawable(0);
            a.recycle();
            if (layer == null) {
                layer = inflateChild(r, parser, attrs, theme);
            }
            switch (name) {
                case "background":
                    mBackground = adopt(layer);
                    break;
                case "foreground":
                    mForeground = adopt(layer);
                    break;
                default:
                    mMonochrome = adopt(layer);
                    break;
            }
        }
    }

    public Drawable getBackground() {
        return mBackground;
    }

    public Drawable getForeground() {
        return mForeground;
    }

    public Drawable getMonochrome() {
        return mMonochrome;
    }

    public static float getExtraInsetFraction() {
        return EXTRA_INSET_PERCENTAGE;
    }

    /** The mask in bounds coordinates (empty until the bounds are set). */
    public Path getIconMask() {
        return mMask;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        final int cx = bounds.centerX();
        final int cy = bounds.centerY();
        final int halfWidth = Math.round(bounds.width() / (VIEWPORT_SCALE * 2));
        final int halfHeight = Math.round(bounds.height() / (VIEWPORT_SCALE * 2));
        mLayerBounds.set(cx - halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight);
        if (mBackground != null) {
            mBackground.setBounds(mLayerBounds);
        }
        if (mForeground != null) {
            mForeground.setBounds(mLayerBounds);
        }
        if (mMonochrome != null) {
            mMonochrome.setBounds(mLayerBounds);
        }
        final float radius = Math.min(bounds.width(), bounds.height()) * MASK_CORNER;
        mMask.reset();
        mMask.addRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom, radius, radius,
                Path.Direction.CW);
    }

    @Override
    public void draw(Canvas canvas) {
        final Rect b = getBounds();
        if (b.isEmpty()) {
            return;
        }
        final int count = mAlpha < 255
                ? canvas.saveLayerAlpha(b.left, b.top, b.right, b.bottom, mAlpha)
                : canvas.save();
        canvas.clipPath(mMask);
        if (mBackground != null) {
            mBackground.draw(canvas);
        }
        if (mForeground != null) {
            mForeground.draw(canvas);
        }
        canvas.restoreToCount(count);
    }

    @Override
    public int getIntrinsicWidth() {
        return viewport(Math.max(intrinsicWidth(mBackground), intrinsicWidth(mForeground)));
    }

    @Override
    public int getIntrinsicHeight() {
        return viewport(Math.max(intrinsicHeight(mBackground), intrinsicHeight(mForeground)));
    }

    private static int intrinsicWidth(Drawable d) {
        return d == null ? -1 : d.getIntrinsicWidth();
    }

    private static int intrinsicHeight(Drawable d) {
        return d == null ? -1 : d.getIntrinsicHeight();
    }

    private static int viewport(int layerSize) {
        return layerSize <= 0 ? -1 : (int) (layerSize * VIEWPORT_SCALE);
    }

    @Override
    public int getOpacity() {
        return mOpacityOverride != PixelFormat.UNKNOWN ? mOpacityOverride
                : PixelFormat.TRANSLUCENT;
    }

    public void setOpacity(int opacity) {
        mOpacityOverride = opacity;
    }

    @Override
    public void setAlpha(int alpha) {
        if (mAlpha != alpha) {
            mAlpha = alpha;
            invalidateSelf();
        }
    }

    @Override
    public int getAlpha() {
        return mAlpha;
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        if (mBackground != null) {
            mBackground.setColorFilter(colorFilter);
        }
        if (mForeground != null) {
            mForeground.setColorFilter(colorFilter);
        }
    }

    @Override
    public void setDither(boolean dither) {
        if (mBackground != null) {
            mBackground.setDither(dither);
        }
        if (mForeground != null) {
            mForeground.setDither(dither);
        }
    }

    @Override
    public boolean isStateful() {
        return (mBackground != null && mBackground.isStateful())
                || (mForeground != null && mForeground.isStateful());
    }

    @Override
    protected boolean onStateChange(int[] state) {
        boolean changed = false;
        if (mBackground != null) {
            changed |= mBackground.setState(state);
        }
        if (mForeground != null) {
            changed |= mForeground.setState(state);
        }
        return changed;
    }

    @Override
    public void invalidateDrawable(Drawable who) {
        invalidateSelf();
    }

    @Override
    public void scheduleDrawable(Drawable who, Runnable what, long when) {
        scheduleSelf(what, when);
    }

    @Override
    public void unscheduleDrawable(Drawable who, Runnable what) {
        unscheduleSelf(what);
    }
}
