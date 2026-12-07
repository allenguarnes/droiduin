/*
 * Copyright (C) 2015 The Android Open Source Project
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

// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/Icon.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BlendMode;
import android.graphics.PorterDuff;
import android.net.Uri;
import android.os.Handler;
import android.os.Message;
import android.text.TextUtils;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;

/**
 * An image from a resource, a bitmap, compressed bytes or a URI, loaded into a
 * {@link Drawable} on demand with its tint. Resources of other packages are unknown
 * (Droiduin keeps no package database), so such icons load as null, as AOSP does for a
 * missing package. Parceled as AOSP parcels it (the bitmap inline, not in ashmem).
 */
public final class Icon implements android.os.Parcelable {
    private static final String TAG = "Icon";

    public static final android.os.Parcelable.Creator<android.graphics.drawable.Icon> CREATOR =
            new android.os.Parcelable.Creator<Icon>() {
                @Override
                public Icon createFromParcel(android.os.Parcel in) {
                    return new Icon(in);
                }

                @Override
                public Icon[] newArray(int size) {
                    return new Icon[size];
                }
            };
    public static final int TYPE_ADAPTIVE_BITMAP = 5;
    public static final int TYPE_BITMAP = 1;
    public static final int TYPE_DATA = 3;
    public static final int TYPE_RESOURCE = 2;
    public static final int TYPE_URI = 4;
    public static final int TYPE_URI_ADAPTIVE_BITMAP = 6;

    private final int mType;

    private ColorStateList mTintList;
    private BlendMode mBlendMode = BlendMode.SRC_IN;

    // TYPE_BITMAP, TYPE_ADAPTIVE_BITMAP: Bitmap; TYPE_RESOURCE: Resources; TYPE_DATA: byte[]
    private Object mObj1;
    // TYPE_RESOURCE: package name; TYPE_URI, TYPE_URI_ADAPTIVE_BITMAP: uri string
    private String mString1;
    // TYPE_RESOURCE: resId; TYPE_DATA: data length
    private int mInt1;
    // TYPE_DATA: data offset
    private int mInt2;

    Icon() {
        this(0);
    }

    private Icon(int type) {
        mType = type;
    }

    private Icon(android.os.Parcel in) {
        this(in.readInt());
        switch (mType) {
            case TYPE_BITMAP:
            case TYPE_ADAPTIVE_BITMAP:
                mObj1 = Bitmap.CREATOR.createFromParcel(in);
                break;
            case TYPE_RESOURCE:
                mString1 = in.readString();
                mInt1 = in.readInt();
                in.readBoolean(); // mUseMonochrome: no monochrome icons here
                in.readFloat(); // mInsetScale
                break;
            case TYPE_DATA:
                final int len = in.readInt();
                final byte[] a = in.readBlob();
                if (len != a.length) {
                    throw new RuntimeException("internal unparceling error: blob length ("
                            + a.length + ") != expected length (" + len + ")");
                }
                mInt1 = len;
                mObj1 = a;
                break;
            case TYPE_URI:
            case TYPE_URI_ADAPTIVE_BITMAP:
                mString1 = in.readString();
                break;
            default:
                throw new RuntimeException("invalid "
                        + this.getClass().getSimpleName() + " type in parcel: " + mType);
        }
        if (in.readInt() == 1) {
            mTintList = ColorStateList.CREATOR.createFromParcel(in);
        }
        // AOSP's BlendMode value is the SkBlendMode, which our ordinals are.
        int mode = in.readInt();
        BlendMode[] modes = BlendMode.values();
        mBlendMode = mode >= 0 && mode < modes.length ? modes[mode] : null;
    }

    /** The bitmap of a bitmap icon, else null (AOSP's hidden getter throws instead). */
    @droiduin.Internal
    public Bitmap getBitmap() {
        return mType == TYPE_BITMAP || mType == TYPE_ADAPTIVE_BITMAP ? (Bitmap) mObj1 : null;
    }

    public int getType() {
        return mType;
    }

    private void checkType(int... types) {
        for (int t : types) {
            if (mType == t) {
                return;
            }
        }
        throw new IllegalStateException("called on a " + typeToString(mType) + " icon");
    }

    public String getResPackage() {
        checkType(TYPE_RESOURCE);
        return mString1;
    }

    public int getResId() {
        checkType(TYPE_RESOURCE);
        return mInt1;
    }

    public Uri getUri() {
        checkType(TYPE_URI, TYPE_URI_ADAPTIVE_BITMAP);
        return Uri.parse(mString1);
    }

    private static String typeToString(int x) {
        switch (x) {
            case TYPE_BITMAP: return "BITMAP";
            case TYPE_ADAPTIVE_BITMAP: return "BITMAP_MASKABLE";
            case TYPE_DATA: return "DATA";
            case TYPE_RESOURCE: return "RESOURCE";
            case TYPE_URI: return "URI";
            case TYPE_URI_ADAPTIVE_BITMAP: return "URI_MASKABLE";
            default: return "UNKNOWN";
        }
    }

    public void loadDrawableAsync(Context context, Message andThen) {
        if (andThen.getTarget() == null) {
            throw new IllegalArgumentException("callback message must have a target handler");
        }
        runAsync(() -> {
            andThen.obj = loadDrawable(context);
            andThen.sendToTarget();
        });
    }

    public void loadDrawableAsync(Context context, OnDrawableLoadedListener listener,
            Handler handler) {
        runAsync(() -> {
            Drawable d = loadDrawable(context);
            handler.post(() -> listener.onDrawableLoaded(d));
        });
    }

    /** AOSP runs LoadDrawableTask on the AsyncTask pool; a short-lived thread here. */
    private static void runAsync(Runnable task) {
        Thread t = new Thread(task, "Icon.loadDrawableAsync");
        t.setDaemon(true);
        t.start();
    }

    public Drawable loadDrawable(Context context) {
        final Drawable result = loadDrawableInner(context);
        if (result != null && hasTint()) {
            result.mutate();
            result.setTintList(mTintList);
            result.setTintBlendMode(mBlendMode);
        }
        return result;
    }

    /** Loads the drawable, without the tint. */
    private Drawable loadDrawableInner(Context context) {
        switch (mType) {
            case TYPE_BITMAP:
                return new BitmapDrawable(context.getResources(), (Bitmap) mObj1);
            case TYPE_ADAPTIVE_BITMAP:
                return new AdaptiveIconDrawable(null,
                        new BitmapDrawable(context.getResources(), (Bitmap) mObj1));
            case TYPE_RESOURCE:
                if (mObj1 == null) {
                    String resPackage = mString1;
                    if (TextUtils.isEmpty(resPackage)) {
                        resPackage = context.getPackageName();
                    }
                    if ("android".equals(resPackage)) {
                        mObj1 = Resources.getSystem();
                    } else if (resPackage.equals(context.getPackageName())) {
                        mObj1 = context.getResources();
                    } else {
                        Log.e(TAG, "Unable to find pkg=" + resPackage + " for icon " + this);
                        return null;
                    }
                }
                try {
                    return ((Resources) mObj1).getDrawable(mInt1, context.getTheme());
                } catch (RuntimeException e) { // as AOSP: any failure of the load
                    Log.e(TAG, String.format("Unable to load resource 0x%08x from pkg=%s",
                            mInt1, mString1), e);
                }
                return null;
            case TYPE_DATA:
                return new BitmapDrawable(context.getResources(),
                        BitmapFactory.decodeByteArray((byte[]) mObj1, mInt2, mInt1));
            case TYPE_URI:
            case TYPE_URI_ADAPTIVE_BITMAP:
                try (InputStream is = getUriInputStream(context)) {
                    if (is == null) {
                        return null;
                    }
                    Bitmap bitmap = BitmapFactory.decodeStream(is);
                    if (bitmap == null) {
                        Log.w(TAG, "Unable to decode image from URI: " + mString1);
                        return null;
                    }
                    Drawable d = new BitmapDrawable(context.getResources(), bitmap);
                    return mType == TYPE_URI ? d : new AdaptiveIconDrawable(null, d);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            default:
                return null;
        }
    }

    private InputStream getUriInputStream(Context context) {
        final Uri uri = getUri();
        final String scheme = uri.getScheme();
        try {
            if (ContentResolver.SCHEME_CONTENT.equals(scheme)) {
                return context.getContentResolver().openInputStream(uri);
            }
            // file: URIs open directly (AOSP goes through the resolver, which does the same).
            return new FileInputStream(new File(ContentResolver.SCHEME_FILE.equals(scheme)
                    ? uri.getPath() : mString1));
        } catch (FileNotFoundException e) {
            Log.w(TAG, "Unable to load image from URI: " + uri, e);
            return null;
        }
    }

    public static android.graphics.drawable.Icon createWithResource(Context context, int resId) {
        if (context == null) {
            throw new IllegalArgumentException("Context must not be null.");
        }
        final Icon rep = new Icon(TYPE_RESOURCE);
        rep.mInt1 = resId;
        rep.mString1 = context.getPackageName();
        return rep;
    }

    public static android.graphics.drawable.Icon createWithResource(String resPackage, int resId) {
        if (resPackage == null) {
            throw new IllegalArgumentException("Resource package name must not be null.");
        }
        final Icon rep = new Icon(TYPE_RESOURCE);
        rep.mInt1 = resId;
        rep.mString1 = resPackage;
        return rep;
    }

    public static android.graphics.drawable.Icon createWithBitmap(Bitmap bits) {
        if (bits == null) {
            throw new IllegalArgumentException("Bitmap must not be null.");
        }
        final Icon rep = new Icon(TYPE_BITMAP);
        rep.mObj1 = bits;
        return rep;
    }

    public static android.graphics.drawable.Icon createWithAdaptiveBitmap(Bitmap bits) {
        if (bits == null) {
            throw new IllegalArgumentException("Bitmap must not be null.");
        }
        final Icon rep = new Icon(TYPE_ADAPTIVE_BITMAP);
        rep.mObj1 = bits;
        return rep;
    }

    public static android.graphics.drawable.Icon createWithData(byte[] data, int offset,
            int length) {
        if (data == null) {
            throw new IllegalArgumentException("Data must not be null.");
        }
        final Icon rep = new Icon(TYPE_DATA);
        rep.mObj1 = data;
        rep.mInt1 = length;
        rep.mInt2 = offset;
        return rep;
    }

    public static android.graphics.drawable.Icon createWithContentUri(String uri) {
        if (uri == null) {
            throw new IllegalArgumentException("Uri must not be null.");
        }
        final Icon rep = new Icon(TYPE_URI);
        rep.mString1 = uri;
        return rep;
    }

    public static android.graphics.drawable.Icon createWithContentUri(Uri uri) {
        if (uri == null) {
            throw new IllegalArgumentException("Uri must not be null.");
        }
        return createWithContentUri(uri.toString());
    }

    public static android.graphics.drawable.Icon createWithAdaptiveBitmapContentUri(String uri) {
        if (uri == null) {
            throw new IllegalArgumentException("Uri must not be null.");
        }
        final Icon rep = new Icon(TYPE_URI_ADAPTIVE_BITMAP);
        rep.mString1 = uri;
        return rep;
    }

    public static android.graphics.drawable.Icon createWithAdaptiveBitmapContentUri(Uri uri) {
        if (uri == null) {
            throw new IllegalArgumentException("Uri must not be null.");
        }
        return createWithAdaptiveBitmapContentUri(uri.toString());
    }

    public static android.graphics.drawable.Icon createWithFilePath(String path) {
        if (path == null) {
            throw new IllegalArgumentException("Path must not be null.");
        }
        final Icon rep = new Icon(TYPE_URI);
        rep.mString1 = path;
        return rep;
    }

    public android.graphics.drawable.Icon setTint(int tint) {
        return setTintList(ColorStateList.valueOf(tint));
    }

    public android.graphics.drawable.Icon setTintList(ColorStateList tintList) {
        mTintList = tintList;
        return this;
    }

    public android.graphics.drawable.Icon setTintMode(PorterDuff.Mode mode) {
        mBlendMode = Drawable.blendOf(mode);
        return this;
    }

    public android.graphics.drawable.Icon setTintBlendMode(BlendMode mode) {
        mBlendMode = mode;
        return this;
    }

    private boolean hasTint() {
        return (mTintList != null) || (mBlendMode != BlendMode.SRC_IN);
    }

    @Override
    public String toString() {
        final StringBuilder sb = new StringBuilder("Icon(typ=").append(typeToString(mType));
        switch (mType) {
            case TYPE_BITMAP:
            case TYPE_ADAPTIVE_BITMAP:
                sb.append(" size=").append(((Bitmap) mObj1).getWidth()).append("x")
                        .append(((Bitmap) mObj1).getHeight());
                break;
            case TYPE_RESOURCE:
                sb.append(" pkg=").append(mString1).append(" id=")
                        .append(String.format("0x%08x", mInt1));
                break;
            case TYPE_DATA:
                sb.append(" len=").append(mInt1);
                if (mInt2 != 0) {
                    sb.append(" off=").append(mInt2);
                }
                break;
            case TYPE_URI:
            case TYPE_URI_ADAPTIVE_BITMAP:
                sb.append(" uri=").append(mString1);
                break;
            default:
                break;
        }
        if (mTintList != null) {
            sb.append(" tint=").append(mTintList);
        }
        if (mBlendMode != BlendMode.SRC_IN) {
            sb.append(" mode=").append(mBlendMode);
        }
        return sb.append(")").toString();
    }

    public int describeContents() {
        return (mType == TYPE_BITMAP || mType == TYPE_ADAPTIVE_BITMAP || mType == TYPE_DATA)
                ? android.os.Parcelable.CONTENTS_FILE_DESCRIPTOR : 0;
    }

    public void writeToParcel(android.os.Parcel dest, int flags) {
        dest.writeInt(mType);
        switch (mType) {
            case TYPE_BITMAP:
            case TYPE_ADAPTIVE_BITMAP:
                getBitmap().writeToParcel(dest, flags);
                break;
            case TYPE_RESOURCE:
                dest.writeString(getResPackage());
                dest.writeInt(getResId());
                dest.writeBoolean(false); // mUseMonochrome
                dest.writeFloat(0f); // mInsetScale
                break;
            case TYPE_DATA:
                dest.writeInt(mInt1);
                dest.writeBlob((byte[]) mObj1, mInt2, mInt1);
                break;
            case TYPE_URI:
            case TYPE_URI_ADAPTIVE_BITMAP:
                dest.writeString(mString1);
                break;
            default:
                break;
        }
        if (mTintList == null) {
            dest.writeInt(0);
        } else {
            dest.writeInt(1);
            mTintList.writeToParcel(dest, flags);
        }
        dest.writeInt(mBlendMode == null ? -1 : mBlendMode.ordinal());
    }

    public static interface OnDrawableLoadedListener {
        public void onDrawableLoaded(android.graphics.drawable.Drawable p0);
    }
}
