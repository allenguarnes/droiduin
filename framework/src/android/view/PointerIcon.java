/*
 * Copyright (C) 2011 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/core/java/android/view/PointerIcon.java @ android-15.0.0_r36

package android.view;

/**
 * A mouse pointer shape: a system type or a custom bitmap with a hot spot. System icons carry
 * only their type (the display picks the shape); custom ones keep their bitmap. Not parcelable
 * here.
 */
public final class PointerIcon implements android.os.Parcelable {
    /** System icons parcel as their type; custom ones carry their bitmap (Bitmap's parcel). */
    public static final android.os.Parcelable.Creator<android.view.PointerIcon> CREATOR =
            new android.os.Parcelable.Creator<PointerIcon>() {
        @Override
        public PointerIcon createFromParcel(android.os.Parcel in) {
            final int type = in.readInt();
            if (type != TYPE_CUSTOM) {
                return getSystemIcon(type);
            }
            final PointerIcon icon = create(android.graphics.Bitmap.CREATOR.createFromParcel(in),
                    in.readFloat(), in.readFloat());
            in.readBoolean(); // AOSP's native drop-shadow flag, unused here
            return icon;
        }

        @Override
        public PointerIcon[] newArray(int size) {
            return new PointerIcon[size];
        }
    };
    public static final int TYPE_ALIAS = 1010;
    public static final int TYPE_ALL_SCROLL = 1013;
    public static final int TYPE_ARROW = 1000;
    public static final int TYPE_CELL = 1006;
    public static final int TYPE_CONTEXT_MENU = 1001;
    public static final int TYPE_COPY = 1011;
    public static final int TYPE_CROSSHAIR = 1007;
    @Deprecated public static final int TYPE_DEFAULT = 1000;
    public static final int TYPE_GRAB = 1020;
    public static final int TYPE_GRABBING = 1021;
    public static final int TYPE_HAND = 1002;
    public static final int TYPE_HANDWRITING = 1022;
    public static final int TYPE_HELP = 1003;
    public static final int TYPE_HORIZONTAL_DOUBLE_ARROW = 1014;
    public static final int TYPE_NO_DROP = 1012;
    public static final int TYPE_NULL = 0;
    public static final int TYPE_TEXT = 1008;
    public static final int TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW = 1017;
    public static final int TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW = 1016;
    public static final int TYPE_VERTICAL_DOUBLE_ARROW = 1015;
    public static final int TYPE_VERTICAL_TEXT = 1009;
    public static final int TYPE_WAIT = 1004;
    public static final int TYPE_ZOOM_IN = 1018;
    public static final int TYPE_ZOOM_OUT = 1019;
    /** AOSP's hidden type of a bitmap icon. */
    private static final int TYPE_CUSTOM = -1;
    private static final android.util.SparseArray<PointerIcon> SYSTEM_ICONS =
            new android.util.SparseArray<>();

    private final int mType;
    private android.graphics.Bitmap mBitmap;
    private float mHotSpotX;
    private float mHotSpotY;

    private PointerIcon(int type) {
        mType = type;
    }

    public static android.view.PointerIcon create(android.graphics.Bitmap bitmap, float hotSpotX, float hotSpotY) {
        if (bitmap == null) {
            throw new IllegalArgumentException("bitmap must not be null");
        }
        validateHotSpot(bitmap, hotSpotX, hotSpotY, false /* isScaled */);
        PointerIcon icon = new PointerIcon(TYPE_CUSTOM);
        icon.mBitmap = bitmap;
        icon.mHotSpotX = hotSpotX;
        icon.mHotSpotY = hotSpotY;
        return icon;
    }

    public int describeContents() {
        return 0;
    }

    /** AOSP: one shared instance per type; the context does not change the shape. */
    public static android.view.PointerIcon getSystemIcon(android.content.Context context, int type) {
        if (context == null) {
            throw new IllegalArgumentException("context must not be null");
        }
        return getSystemIcon(type);
    }

    private static PointerIcon getSystemIcon(int type) {
        if (type == TYPE_CUSTOM) {
            throw new IllegalArgumentException("cannot get system icon for TYPE_CUSTOM");
        }
        synchronized (SYSTEM_ICONS) {
            PointerIcon icon = SYSTEM_ICONS.get(type);
            if (icon == null) {
                icon = new PointerIcon(type);
                SYSTEM_ICONS.put(type, icon);
            }
            return icon;
        }
    }

    /**
     * AOSP: a {@code <pointer-icon>} XML resource with a bitmap drawable and its hot spot.
     * Animated (AnimationDrawable) icons keep their first frame.
     */
    public static android.view.PointerIcon load(android.content.res.Resources resources, int resourceId) {
        if (resources == null) {
            throw new IllegalArgumentException("resources must not be null");
        }
        final int bitmapRes;
        final float hotSpotX;
        final float hotSpotY;
        try (android.content.res.XmlResourceParser parser = resources.getXml(resourceId)) {
            int event;
            while ((event = parser.next()) != org.xmlpull.v1.XmlPullParser.START_TAG
                    && event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                // Skip to the root element.
            }
            if (event != org.xmlpull.v1.XmlPullParser.START_TAG
                    || !"pointer-icon".equals(parser.getName())) {
                throw new IllegalArgumentException("Expected <pointer-icon>");
            }
            final android.content.res.TypedArray a = resources.obtainAttributes(parser, ATTRS);
            bitmapRes = a.getResourceId(ATTR_BITMAP, 0);
            hotSpotX = a.getDimension(ATTR_HOT_SPOT_X, 0);
            hotSpotY = a.getDimension(ATTR_HOT_SPOT_Y, 0);
            a.recycle();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Exception parsing pointer icon resource.", ex);
        }
        if (bitmapRes == 0) {
            throw new IllegalArgumentException("<pointer-icon> is missing bitmap attribute.");
        }
        android.graphics.drawable.Drawable drawable = resources.getDrawable(bitmapRes, null);
        if (drawable instanceof android.graphics.drawable.AnimationDrawable frames) {
            drawable = frames.getFrame(0);
        }
        if (!(drawable instanceof android.graphics.drawable.BitmapDrawable bitmapDrawable)) {
            throw new IllegalArgumentException("<pointer-icon> bitmap attribute must "
                    + "refer to a bitmap drawable.");
        }
        final android.graphics.Bitmap bitmap = bitmapDrawable.getBitmap();
        validateHotSpot(bitmap, hotSpotX, hotSpotY, true /* isScaled */);
        PointerIcon icon = new PointerIcon(TYPE_CUSTOM);
        icon.mBitmap = bitmap;
        icon.mHotSpotX = hotSpotX;
        icon.mHotSpotY = hotSpotY;
        return icon;
    }

    /** {@code <pointer-icon>}'s attributes, sorted by id as obtainAttributes needs. */
    private static final int[] ATTRS = sortedAttrs();
    private static final int ATTR_BITMAP = java.util.Arrays.binarySearch(ATTRS, android.R.attr.bitmap);
    private static final int ATTR_HOT_SPOT_X = java.util.Arrays.binarySearch(ATTRS, android.R.attr.hotSpotX);
    private static final int ATTR_HOT_SPOT_Y = java.util.Arrays.binarySearch(ATTRS, android.R.attr.hotSpotY);

    private static int[] sortedAttrs() {
        int[] attrs = {android.R.attr.bitmap, android.R.attr.hotSpotX, android.R.attr.hotSpotY};
        java.util.Arrays.sort(attrs);
        return attrs;
    }

    /** AOSP's hidden getType: a TYPE_ constant. */
    @droiduin.Internal
    public int getType() {
        return mType;
    }

    /** AOSP's hidden getBitmap: the image of a bitmap icon, null for a system one. */
    @droiduin.Internal
    public android.graphics.Bitmap getBitmap() {
        return mBitmap;
    }

    /** AOSP's hidden getHotSpotX, px in the bitmap. */
    @droiduin.Internal
    public float getHotSpotX() {
        return mHotSpotX;
    }

    /** AOSP's hidden getHotSpotY, px in the bitmap. */
    @droiduin.Internal
    public float getHotSpotY() {
        return mHotSpotY;
    }

    public void writeToParcel(android.os.Parcel out, int flags) {
        out.writeInt(mType);
        if (mType != TYPE_CUSTOM) {
            return; // re-created from the type when read
        }
        mBitmap.writeToParcel(out, flags);
        out.writeFloat(mHotSpotX);
        out.writeFloat(mHotSpotY);
        out.writeBoolean(false);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof PointerIcon otherIcon)) {
            return false;
        }
        return mType == otherIcon.mType && mBitmap == otherIcon.mBitmap
                && mHotSpotX == otherIcon.mHotSpotX && mHotSpotY == otherIcon.mHotSpotY;
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(mType, System.identityHashCode(mBitmap), mHotSpotX,
                mHotSpotY);
    }

    @Override
    public String toString() {
        return "PointerIcon{type=" + mType + ", hotspotX=" + mHotSpotX + ", hotspotY="
                + mHotSpotY + "}";
    }

    private static void validateHotSpot(android.graphics.Bitmap bitmap, float hotSpotX,
            float hotSpotY, boolean isScaled) {
        // Lenient for scaled icons: bitmaps have an integer size.
        if (hotSpotX < 0 || (isScaled ? (int) hotSpotX > bitmap.getWidth()
                : hotSpotX >= bitmap.getWidth())) {
            throw new IllegalArgumentException("x hotspot lies outside of the bitmap area");
        }
        if (hotSpotY < 0 || (isScaled ? (int) hotSpotY > bitmap.getHeight()
                : hotSpotY >= bitmap.getHeight())) {
            throw new IllegalArgumentException("y hotspot lies outside of the bitmap area");
        }
    }
}
