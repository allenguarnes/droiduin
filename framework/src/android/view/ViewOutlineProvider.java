/*
 * Copyright (C) 2014 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/view/ViewOutlineProvider.java @ android-15.0.0_r36
package android.view;

import android.graphics.Outline;
import android.graphics.drawable.Drawable;

/** Builds a view's outline, used for its elevation shadow and outline clipping. */
public abstract class ViewOutlineProvider {
    /**
     * The background Drawable's outline; without one, the view's bounds with alpha 0 (no
     * shadow). A plain background color has a ColorDrawable's outline.
     */
    public static final ViewOutlineProvider BACKGROUND = new ViewOutlineProvider() {
        @Override
        public void getOutline(View view, Outline outline) {
            if (view.getBackgroundColorOutline(outline)) {
                return;
            }
            Drawable background = view.getBackground();
            if (background != null) {
                background.getOutline(outline);
            } else {
                outline.setRect(0, 0, view.getWidth(), view.getHeight());
                outline.setAlpha(0.0f);
            }
        }
    };

    /** The view's bounds, opaque. */
    public static final ViewOutlineProvider BOUNDS = new ViewOutlineProvider() {
        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRect(0, 0, view.getWidth(), view.getHeight());
        }
    };

    /** The view's bounds inside its padding, opaque. */
    public static final ViewOutlineProvider PADDED_BOUNDS = new ViewOutlineProvider() {
        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRect(view.getPaddingLeft(),
                    view.getPaddingTop(),
                    view.getWidth() - view.getPaddingRight(),
                    view.getHeight() - view.getPaddingBottom());
        }
    };

    public ViewOutlineProvider() {
    }

    /** Fills {@code outline} for {@code view}; called again after invalidateOutline. */
    public abstract void getOutline(View view, Outline outline);
}
