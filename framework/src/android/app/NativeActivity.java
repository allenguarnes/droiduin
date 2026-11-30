/*
 * Copyright (C) 2010 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/app/NativeActivity.java @ android-15.0.0_r36

package android.app;

import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.view.InputQueue;
import android.view.SurfaceHolder;
import android.view.ViewTreeObserver.OnGlobalLayoutListener;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;

import dalvik.system.BaseDexClassLoader;

import droiduin.ndk.NativeContentView;

import java.io.File;

/**
 * An activity implemented purely in native code: loads the library named by the
 * {@link #META_DATA_LIB_NAME} meta-data ("main" by default) and calls its
 * {@link #META_DATA_FUNC_NAME} ({@code ANativeActivity_onCreate}) with an
 * {@code ANativeActivity}, then forwards the lifecycle, window and input to its callbacks
 * (natives in {@code ndk/shim/activity.rs}).
 *
 * <p>Android hands the window's own surface and input channel to the activity
 * ({@code Window.takeSurface}/{@code takeInputQueue}). Here the content view is a
 * {@link NativeContentView}: a full-window SurfaceView whose holder calls this activity's
 * {@link SurfaceHolder.Callback2} methods, and which queues the window's input for the
 * native {@code AInputQueue}. The queue exists while that view is attached to the window.
 */
public class NativeActivity extends Activity implements SurfaceHolder.Callback2,
        InputQueue.Callback, OnGlobalLayoutListener {
    static {
        droiduin.Native.bind(NativeActivity.class);
    }

    public static final String META_DATA_LIB_NAME = "android.app.lib_name";
    public static final String META_DATA_FUNC_NAME = "android.app.func_name";

    private static final String KEY_NATIVE_SAVED_STATE = "android:native_state";

    // nEvent codes (ndk/shim/activity.rs).
    private static final int EV_START = 0;
    private static final int EV_RESUME = 1;
    private static final int EV_PAUSE = 2;
    private static final int EV_STOP = 3;
    private static final int EV_LOW_MEMORY = 4;
    private static final int EV_CONFIGURATION = 5;
    private static final int EV_FOCUS = 6;
    private static final int EV_REDRAW = 7;
    private static final int EV_SURFACE_DESTROYED = 8;
    private static final int EV_INPUT_QUEUE_DESTROYED = 9;

    // fromNative requests (ndk/shim/activity.rs).
    private static final int REQ_FINISH = 0;
    private static final int REQ_WINDOW_FORMAT = 1;
    private static final int REQ_WINDOW_FLAGS = 2;
    private static final int REQ_SHOW_IME = 3;
    private static final int REQ_HIDE_IME = 4;

    private NativeContentView mNativeContentView;
    private InputMethodManager mIMM;
    private long mNativeHandle;
    private InputQueue mCurInputQueue;
    private SurfaceHolder mCurSurfaceHolder;

    private final int[] mLocation = new int[2];
    private int mLastContentX;
    private int mLastContentY;
    private int mLastContentWidth;
    private int mLastContentHeight;

    private boolean mDestroyed;

    public NativeActivity() {
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        String libname = "main";
        String funcname = "ANativeActivity_onCreate";

        mIMM = getSystemService(InputMethodManager.class);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        mNativeContentView = new NativeContentView(this);
        mNativeContentView.getHolder().addCallback(this);
        setContentView(mNativeContentView);
        mNativeContentView.requestFocus();
        mNativeContentView.getViewTreeObserver().addOnGlobalLayoutListener(this);

        try {
            ActivityInfo ai = getPackageManager().getActivityInfo(
                    getIntent().getComponent(), PackageManager.GET_META_DATA);
            if (ai.metaData != null) {
                String ln = ai.metaData.getString(META_DATA_LIB_NAME);
                if (ln != null) {
                    libname = ln;
                }
                ln = ai.metaData.getString(META_DATA_FUNC_NAME);
                if (ln != null) {
                    funcname = ln;
                }
            }
        } catch (PackageManager.NameNotFoundException e) {
            throw new RuntimeException("Error getting activity info", e);
        }

        ClassLoader loader = getClassLoader();
        String path = loader instanceof BaseDexClassLoader dex ? dex.findLibrary(libname) : null;
        if (path == null) {
            throw new IllegalArgumentException("Unable to find native library " + libname
                    + " using classloader: " + loader);
        }

        byte[] nativeSavedState = savedInstanceState != null
                ? savedInstanceState.getByteArray(KEY_NATIVE_SAVED_STATE) : null;

        long lib = nLoad(path, loader);
        mNativeHandle = nCreate(lib, funcname, getAbsolutePath(getFilesDir()),
                getAbsolutePath(getExternalFilesDir(null)), getAbsolutePath(getObbDir()),
                Build.VERSION.SDK_INT, getAssets(), nativeSavedState);
        if (mNativeHandle == 0) {
            throw new UnsatisfiedLinkError("Unable to load native library \"" + path + "\"");
        }
        super.onCreate(savedInstanceState);
    }

    private static String getAbsolutePath(File file) {
        return file != null ? file.getAbsolutePath() : null;
    }

    @Override
    protected void onDestroy() {
        mDestroyed = true;
        mCurSurfaceHolder = null;
        if (mCurInputQueue != null) {
            mNativeContentView.setQueue(0);
            mCurInputQueue = null;
        }
        // The window and queue go before onDestroy (natively).
        nDestroy(mNativeHandle);
        mNativeHandle = 0;
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        super.onPause();
        nEvent(mNativeHandle, EV_PAUSE, 0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        nEvent(mNativeHandle, EV_RESUME, 0);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        byte[] state = nSaveInstanceState(mNativeHandle);
        if (state != null) {
            outState.putByteArray(KEY_NATIVE_SAVED_STATE, state);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        nEvent(mNativeHandle, EV_START, 0);
    }

    @Override
    protected void onStop() {
        super.onStop();
        nEvent(mNativeHandle, EV_STOP, 0);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!mDestroyed) {
            nEvent(mNativeHandle, EV_CONFIGURATION, 0);
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        if (!mDestroyed) {
            nEvent(mNativeHandle, EV_LOW_MEMORY, 0);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!mDestroyed) {
            nEvent(mNativeHandle, EV_FOCUS, hasFocus ? 1 : 0);
        }
    }

    public void surfaceCreated(SurfaceHolder holder) {
        if (!mDestroyed) {
            mCurSurfaceHolder = holder;
            nSurfaceCreated(mNativeHandle, holder.getSurface());
        }
    }

    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (!mDestroyed) {
            mCurSurfaceHolder = holder;
            nSurfaceChanged(mNativeHandle);
        }
    }

    public void surfaceRedrawNeeded(SurfaceHolder holder) {
        if (!mDestroyed) {
            mCurSurfaceHolder = holder;
            nEvent(mNativeHandle, EV_REDRAW, 0);
        }
    }

    public void surfaceDestroyed(SurfaceHolder holder) {
        mCurSurfaceHolder = null;
        if (!mDestroyed) {
            nEvent(mNativeHandle, EV_SURFACE_DESTROYED, 0);
        }
    }

    public void onInputQueueCreated(InputQueue queue) {
        if (!mDestroyed) {
            mCurInputQueue = queue;
            mNativeContentView.setQueue(nInputQueueCreated(mNativeHandle, mNativeContentView));
        }
    }

    public void onInputQueueDestroyed(InputQueue queue) {
        if (!mDestroyed) {
            // The view stops queueing before the native queue goes.
            mNativeContentView.setQueue(0);
            nEvent(mNativeHandle, EV_INPUT_QUEUE_DESTROYED, 0);
            mCurInputQueue = null;
        }
    }

    public void onGlobalLayout() {
        mNativeContentView.getLocationInWindow(mLocation);
        int w = mNativeContentView.getWidth();
        int h = mNativeContentView.getHeight();
        if (mLocation[0] != mLastContentX || mLocation[1] != mLastContentY
                || w != mLastContentWidth || h != mLastContentHeight) {
            mLastContentX = mLocation[0];
            mLastContentY = mLocation[1];
            mLastContentWidth = w;
            mLastContentHeight = h;
            if (!mDestroyed) {
                nContentRectChanged(mNativeHandle, mLastContentX, mLastContentY,
                        mLastContentX + w, mLastContentY + h);
            }
        }
    }

    /**
     * {@code ANativeActivity_finish} and the window/IME requests, from any thread: run on
     * the main thread.
     */
    private void fromNative(final int what, final int a, final int b) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                switch (what) {
                    case REQ_FINISH -> finish();
                    // The window's format is its content surface's here.
                    case REQ_WINDOW_FORMAT -> mNativeContentView.getHolder().setFormat(a);
                    case REQ_WINDOW_FLAGS -> getWindow().setFlags(a, a | b);
                    case REQ_SHOW_IME -> mIMM.showSoftInput(mNativeContentView, a);
                    case REQ_HIDE_IME -> mIMM.hideSoftInputFromWindow(
                            mNativeContentView.getWindowToken(), a);
                    default -> {
                    }
                }
            }
        });
    }

    private native long nLoad(String path, ClassLoader loader);
    private native long nCreate(long lib, String funcname, String internalDataPath,
            String externalDataPath, String obbPath, int sdkVersion,
            android.content.res.AssetManager assets, byte[] savedState);
    private native void nEvent(long handle, int what, int arg);
    private native void nDestroy(long handle);
    private native byte[] nSaveInstanceState(long handle);
    private native void nSurfaceCreated(long handle, android.view.Surface surface);
    private native void nSurfaceChanged(long handle);
    private native long nInputQueueCreated(long handle, Object view);
    private native void nContentRectChanged(long handle, int left, int top, int right,
            int bottom);
}
