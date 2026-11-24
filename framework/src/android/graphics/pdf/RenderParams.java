/*
 * Copyright (C) 2024 The Android Open Source Project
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
// Derived from AOSP packages/providers/MediaProvider/pdf/framework/java/android/graphics/pdf/RenderParams.java @ android-15.0.0_r36

package android.graphics.pdf;

/** How {@link PdfRenderer.Page#render} draws: the mode and which annotations to include. */
public final class RenderParams {
    public static final int RENDER_MODE_FOR_DISPLAY = 1;
    public static final int RENDER_MODE_FOR_PRINT = 2;
    public static final int FLAG_RENDER_TEXT_ANNOTATIONS = 1 << 1;
    public static final int FLAG_RENDER_HIGHLIGHT_ANNOTATIONS = 1 << 2;
    private static final int RENDER_FLAGS_MASK =
            FLAG_RENDER_TEXT_ANNOTATIONS | FLAG_RENDER_HIGHLIGHT_ANNOTATIONS;

    private final int mRenderMode;
    private final int mRenderFlags;

    private RenderParams(int renderMode, int renderFlags) {
        mRenderMode = renderMode;
        mRenderFlags = renderFlags;
    }

    public int getRenderMode() {
        return mRenderMode;
    }

    public int getRenderFlags() {
        return mRenderFlags;
    }

    public static final class Builder {
        private final int mRenderMode;
        private int mRenderFlags;

        public Builder(int renderMode) {
            mRenderMode = renderMode;
        }

        public Builder setRenderFlags(int renderFlags) {
            return setRenderFlags(renderFlags, RENDER_FLAGS_MASK);
        }

        public Builder setRenderFlags(int renderFlags, int mask) {
            mask &= RENDER_FLAGS_MASK;
            renderFlags &= mask;
            mRenderFlags = renderFlags | (mRenderFlags & ~mask);
            return this;
        }

        public RenderParams build() {
            return new RenderParams(mRenderMode, mRenderFlags);
        }
    }
}
