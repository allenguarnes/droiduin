/*
 * Copyright (C) 2022 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/service/autofill/Presentations.java @ android-15.0.0_r36
package android.service.autofill;

/**
 * How a dataset or field shows: in the dropdown menu (the one Droiduin draws), the fill
 * dialog, or the keyboard's inline suggestions (which Droiduin doesn't show).
 */
public final class Presentations {
    private final android.widget.RemoteViews mMenu;
    private final InlinePresentation mInline;
    private final android.widget.RemoteViews mDialog;
    private final InlinePresentation mInlineTooltip;

    Presentations(android.widget.RemoteViews menu, InlinePresentation inline,
            android.widget.RemoteViews dialog, InlinePresentation inlineTooltip) {
        mMenu = menu;
        mInline = inline;
        mDialog = dialog;
        mInlineTooltip = inlineTooltip;
    }
    public android.widget.RemoteViews getDialogPresentation() {
        return mDialog;
    }
    public android.service.autofill.InlinePresentation getInlinePresentation() {
        return mInline;
    }
    public android.service.autofill.InlinePresentation getInlineTooltipPresentation() {
        return mInlineTooltip;
    }
    public android.widget.RemoteViews getMenuPresentation() {
        return mMenu;
    }
    public static final class Builder {
        private android.widget.RemoteViews mMenu;
        private InlinePresentation mInline;
        private android.widget.RemoteViews mDialog;
        private InlinePresentation mInlineTooltip;
        private boolean mBuilt;

        public Builder() {
        }
        public android.service.autofill.Presentations build() {
            checkNotUsed();
            mBuilt = true;
            if (mMenu == null && mInline == null && mDialog == null) {
                throw new IllegalStateException("No presentation is set.");
            }
            return new Presentations(mMenu, mInline, mDialog, mInlineTooltip);
        }
        public android.service.autofill.Presentations.Builder setDialogPresentation(android.widget.RemoteViews p0) {
            checkNotUsed();
            mDialog = java.util.Objects.requireNonNull(p0);
            return this;
        }
        public android.service.autofill.Presentations.Builder setInlinePresentation(android.service.autofill.InlinePresentation p0) {
            checkNotUsed();
            mInline = java.util.Objects.requireNonNull(p0);
            return this;
        }
        public android.service.autofill.Presentations.Builder setInlineTooltipPresentation(android.service.autofill.InlinePresentation p0) {
            checkNotUsed();
            mInlineTooltip = java.util.Objects.requireNonNull(p0);
            return this;
        }
        public android.service.autofill.Presentations.Builder setMenuPresentation(android.widget.RemoteViews p0) {
            checkNotUsed();
            mMenu = java.util.Objects.requireNonNull(p0);
            return this;
        }

        private void checkNotUsed() {
            if (mBuilt) {
                throw new IllegalStateException(
                        "This Builder should not be reused. Use a new Builder instance instead");
            }
        }
    }
}
