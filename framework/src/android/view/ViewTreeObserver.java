/*
 * Copyright (C) 2006 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/view/ViewTreeObserver.java @ android-15.0.0_r36

package android.view;

import java.util.ArrayList;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Listeners for global changes in a view tree: layout, pre-draw (which may cancel the draw),
 * draw, focus, touch mode, window attach and focus, and scroll. The window's {@code ViewRoot}
 * fires them from its traversals; a view that is not attached hands out a floating observer
 * whose listeners merge into the window's on attach, as in AOSP. Window visibility, gesture
 * exclusion rects and frame commit callbacks are not supported yet.
 */
public final class ViewTreeObserver {
    private CopyOnWriteArrayList<OnWindowFocusChangeListener> mOnWindowFocusListeners;
    private CopyOnWriteArrayList<OnWindowAttachListener> mOnWindowAttachListeners;
    private CopyOnWriteArrayList<OnWindowVisibilityChangeListener> mOnWindowVisibilityListeners;
    private CopyOnWriteArrayList<OnGlobalFocusChangeListener> mOnGlobalFocusListeners;
    private CopyOnWriteArrayList<OnTouchModeChangeListener> mOnTouchModeChangeListeners;
    private CopyOnWriteArrayList<OnGlobalLayoutListener> mOnGlobalLayoutListeners;
    private CopyOnWriteArrayList<OnScrollChangedListener> mOnScrollChangedListeners;
    private CopyOnWriteArrayList<OnPreDrawListener> mOnPreDrawListeners;
    private boolean mInDispatchOnDraw;
    private ArrayList<OnDrawListener> mOnDrawListeners;
    private ArrayList<Runnable> mOnFrameCommitListeners;
    private boolean mAlive = true;

    ViewTreeObserver() {
    }

    /** Takes over the listeners of {@code observer}, which dies. */
    void merge(ViewTreeObserver observer) {
        mOnWindowAttachListeners = merge(mOnWindowAttachListeners,
                observer.mOnWindowAttachListeners);
        mOnWindowFocusListeners = merge(mOnWindowFocusListeners,
                observer.mOnWindowFocusListeners);
        mOnWindowVisibilityListeners = merge(mOnWindowVisibilityListeners,
                observer.mOnWindowVisibilityListeners);
        mOnGlobalFocusListeners = merge(mOnGlobalFocusListeners,
                observer.mOnGlobalFocusListeners);
        mOnGlobalLayoutListeners = merge(mOnGlobalLayoutListeners,
                observer.mOnGlobalLayoutListeners);
        mOnPreDrawListeners = merge(mOnPreDrawListeners, observer.mOnPreDrawListeners);
        if (observer.mOnDrawListeners != null) {
            if (mOnDrawListeners != null) {
                mOnDrawListeners.addAll(observer.mOnDrawListeners);
            } else {
                mOnDrawListeners = observer.mOnDrawListeners;
            }
        }
        if (observer.mOnFrameCommitListeners != null) {
            if (mOnFrameCommitListeners != null) {
                mOnFrameCommitListeners.addAll(observer.captureFrameCommitCallbacks());
            } else {
                mOnFrameCommitListeners = observer.captureFrameCommitCallbacks();
            }
        }
        mOnTouchModeChangeListeners = merge(mOnTouchModeChangeListeners,
                observer.mOnTouchModeChangeListeners);
        mOnScrollChangedListeners = merge(mOnScrollChangedListeners,
                observer.mOnScrollChangedListeners);
        observer.kill();
    }

    private static <T> CopyOnWriteArrayList<T> merge(CopyOnWriteArrayList<T> mine,
            CopyOnWriteArrayList<T> theirs) {
        if (theirs == null) {
            return mine;
        }
        if (mine == null) {
            return theirs;
        }
        mine.addAll(theirs);
        return mine;
    }

    private static <T> CopyOnWriteArrayList<T> add(CopyOnWriteArrayList<T> list, T listener) {
        if (list == null) {
            list = new CopyOnWriteArrayList<>();
        }
        list.add(listener);
        return list;
    }

    private static <T> void remove(CopyOnWriteArrayList<T> list, T listener) {
        if (list != null) {
            list.remove(listener);
        }
    }

    public void addOnWindowAttachListener(OnWindowAttachListener listener) {
        checkIsAlive();
        mOnWindowAttachListeners = add(mOnWindowAttachListeners, listener);
    }

    public void removeOnWindowAttachListener(OnWindowAttachListener victim) {
        checkIsAlive();
        remove(mOnWindowAttachListeners, victim);
    }

    public void addOnWindowFocusChangeListener(OnWindowFocusChangeListener listener) {
        checkIsAlive();
        mOnWindowFocusListeners = add(mOnWindowFocusListeners, listener);
    }

    public void removeOnWindowFocusChangeListener(OnWindowFocusChangeListener victim) {
        checkIsAlive();
        remove(mOnWindowFocusListeners, victim);
    }

    public void addOnGlobalFocusChangeListener(OnGlobalFocusChangeListener listener) {
        checkIsAlive();
        mOnGlobalFocusListeners = add(mOnGlobalFocusListeners, listener);
    }

    public void removeOnGlobalFocusChangeListener(OnGlobalFocusChangeListener victim) {
        checkIsAlive();
        remove(mOnGlobalFocusListeners, victim);
    }

    public void addOnGlobalLayoutListener(OnGlobalLayoutListener listener) {
        checkIsAlive();
        mOnGlobalLayoutListeners = add(mOnGlobalLayoutListeners, listener);
    }

    @Deprecated
    public void removeGlobalOnLayoutListener(OnGlobalLayoutListener victim) {
        removeOnGlobalLayoutListener(victim);
    }

    public void removeOnGlobalLayoutListener(OnGlobalLayoutListener victim) {
        checkIsAlive();
        remove(mOnGlobalLayoutListeners, victim);
    }

    public void addOnPreDrawListener(OnPreDrawListener listener) {
        checkIsAlive();
        mOnPreDrawListeners = add(mOnPreDrawListeners, listener);
    }

    public void removeOnPreDrawListener(OnPreDrawListener victim) {
        checkIsAlive();
        remove(mOnPreDrawListeners, victim);
    }

    public void addOnDrawListener(OnDrawListener listener) {
        checkIsAlive();
        if (mOnDrawListeners == null) {
            mOnDrawListeners = new ArrayList<>();
        }
        if (mInDispatchOnDraw) {
            throw new IllegalStateException("Cannot call addOnDrawListener inside of onDraw");
        }
        mOnDrawListeners.add(listener);
    }

    public void removeOnDrawListener(OnDrawListener victim) {
        checkIsAlive();
        if (mOnDrawListeners == null) {
            return;
        }
        if (mInDispatchOnDraw) {
            throw new IllegalStateException("Cannot call removeOnDrawListener inside of onDraw");
        }
        mOnDrawListeners.remove(victim);
    }

    public void addOnScrollChangedListener(OnScrollChangedListener listener) {
        checkIsAlive();
        mOnScrollChangedListeners = add(mOnScrollChangedListeners, listener);
    }

    public void removeOnScrollChangedListener(OnScrollChangedListener victim) {
        checkIsAlive();
        remove(mOnScrollChangedListeners, victim);
    }

    public void addOnTouchModeChangeListener(OnTouchModeChangeListener listener) {
        checkIsAlive();
        mOnTouchModeChangeListeners = add(mOnTouchModeChangeListeners, listener);
    }

    public void removeOnTouchModeChangeListener(OnTouchModeChangeListener victim) {
        checkIsAlive();
        remove(mOnTouchModeChangeListeners, victim);
    }

    private void checkIsAlive() {
        if (!mAlive) {
            throw new IllegalStateException("This ViewTreeObserver is not alive, call "
                    + "getViewTreeObserver() again");
        }
    }

    /** False once the listeners moved to the window's observer; ask the view again then. */
    public boolean isAlive() {
        return mAlive;
    }

    private void kill() {
        mAlive = false;
    }

    // Dispatch. The copy-on-write lists make adding or removing listeners from a callback safe.

    void dispatchOnWindowAttachedChange(boolean attached) {
        final CopyOnWriteArrayList<OnWindowAttachListener> listeners = mOnWindowAttachListeners;
        if (listeners != null) {
            for (OnWindowAttachListener listener : listeners) {
                if (attached) {
                    listener.onWindowAttached();
                } else {
                    listener.onWindowDetached();
                }
            }
        }
    }

    void dispatchOnWindowFocusChange(boolean hasFocus) {
        final CopyOnWriteArrayList<OnWindowFocusChangeListener> listeners =
                mOnWindowFocusListeners;
        if (listeners != null) {
            for (OnWindowFocusChangeListener listener : listeners) {
                listener.onWindowFocusChanged(hasFocus);
            }
        }
    }

    void dispatchOnWindowVisibilityChange(int visibility) {
        final CopyOnWriteArrayList<OnWindowVisibilityChangeListener> listeners =
                mOnWindowVisibilityListeners;
        if (listeners != null) {
            for (OnWindowVisibilityChangeListener listener : listeners) {
                listener.onWindowVisibilityChanged(visibility);
            }
        }
    }

    void dispatchOnGlobalFocusChange(View oldFocus, View newFocus) {
        final CopyOnWriteArrayList<OnGlobalFocusChangeListener> listeners =
                mOnGlobalFocusListeners;
        if (listeners != null) {
            for (OnGlobalFocusChangeListener listener : listeners) {
                listener.onGlobalFocusChanged(oldFocus, newFocus);
            }
        }
    }

    public void dispatchOnGlobalLayout() {
        final CopyOnWriteArrayList<OnGlobalLayoutListener> listeners = mOnGlobalLayoutListeners;
        if (listeners != null) {
            for (OnGlobalLayoutListener listener : listeners) {
                listener.onGlobalLayout();
            }
        }
    }

    /** Calls every pre-draw listener; true if any of them cancels the draw. */
    public boolean dispatchOnPreDraw() {
        boolean cancelDraw = false;
        final CopyOnWriteArrayList<OnPreDrawListener> listeners = mOnPreDrawListeners;
        if (listeners != null) {
            for (OnPreDrawListener listener : listeners) {
                cancelDraw |= !listener.onPreDraw();
            }
        }
        return cancelDraw;
    }

    public void dispatchOnDraw() {
        if (mOnDrawListeners != null) {
            mInDispatchOnDraw = true;
            try {
                final ArrayList<OnDrawListener> listeners = mOnDrawListeners;
                for (int i = 0, n = listeners.size(); i < n; ++i) {
                    listeners.get(i).onDraw();
                }
            } finally {
                mInDispatchOnDraw = false;
            }
        }
    }

    void dispatchOnTouchModeChanged(boolean inTouchMode) {
        final CopyOnWriteArrayList<OnTouchModeChangeListener> listeners =
                mOnTouchModeChangeListeners;
        if (listeners != null) {
            for (OnTouchModeChangeListener listener : listeners) {
                listener.onTouchModeChanged(inTouchMode);
            }
        }
    }

    void dispatchOnScrollChanged() {
        final CopyOnWriteArrayList<OnScrollChangedListener> listeners = mOnScrollChangedListeners;
        if (listeners != null) {
            for (OnScrollChangedListener listener : listeners) {
                listener.onScrollChanged();
            }
        }
    }

    public void addOnSystemGestureExclusionRectsChangedListener(java.util.function.Consumer<java.util.List<android.graphics.Rect>> p0) {
        throw new droiduin.NotImplemented("android.view.ViewTreeObserver#addOnSystemGestureExclusionRectsChangedListener(java.util.function.Consumer)");
    }
    public void addOnWindowVisibilityChangeListener(OnWindowVisibilityChangeListener listener) {
        checkIsAlive();
        mOnWindowVisibilityListeners = add(mOnWindowVisibilityListeners, listener);
    }
    /** Runs {@code callback} once on the UI thread after the next frame is handed to the compositor. */
    public void registerFrameCommitCallback(Runnable callback) {
        checkIsAlive();
        if (mOnFrameCommitListeners == null) {
            mOnFrameCommitListeners = new ArrayList<>();
        }
        mOnFrameCommitListeners.add(callback);
    }

    /** Takes the frame commit callbacks registered so far (AOSP captureFrameCommitCallbacks). */
    ArrayList<Runnable> captureFrameCommitCallbacks() {
        ArrayList<Runnable> ret = mOnFrameCommitListeners;
        mOnFrameCommitListeners = null;
        return ret;
    }
    public void removeOnSystemGestureExclusionRectsChangedListener(java.util.function.Consumer<java.util.List<android.graphics.Rect>> p0) {
        throw new droiduin.NotImplemented("android.view.ViewTreeObserver#removeOnSystemGestureExclusionRectsChangedListener(java.util.function.Consumer)");
    }
    public void removeOnWindowVisibilityChangeListener(OnWindowVisibilityChangeListener victim) {
        checkIsAlive();
        remove(mOnWindowVisibilityListeners, victim);
    }
    public boolean unregisterFrameCommitCallback(Runnable callback) {
        checkIsAlive();
        if (mOnFrameCommitListeners == null) {
            return false;
        }
        return mOnFrameCommitListeners.remove(callback);
    }

    public static interface OnDrawListener {
        public void onDraw();
    }

    public static interface OnGlobalFocusChangeListener {
        public void onGlobalFocusChanged(android.view.View oldFocus, android.view.View newFocus);
    }

    public static interface OnGlobalLayoutListener {
        public void onGlobalLayout();
    }

    public static interface OnPreDrawListener {
        public boolean onPreDraw();
    }

    public static interface OnScrollChangedListener {
        public void onScrollChanged();
    }

    public static interface OnTouchModeChangeListener {
        public void onTouchModeChanged(boolean isInTouchMode);
    }

    public static interface OnWindowAttachListener {
        public void onWindowAttached();
        public void onWindowDetached();
    }

    public static interface OnWindowFocusChangeListener {
        public void onWindowFocusChanged(boolean hasFocus);
    }

    public static interface OnWindowVisibilityChangeListener {
        public void onWindowVisibilityChanged(int visibility);
    }
}
