/*
 * Copyright (C) 2017 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/widget/SelectionActionModeHelper.java @ android-15.0.0_r36

package android.widget;

import android.view.ActionMode;
import android.view.textclassifier.TextClassification;

/**
 * Helper class for starting selection action mode (AOSP's, on the path it takes for the no-op
 * text classifier: {@code skipTextClassification} is always true here). There is no smart
 * selection, its animation or selection tracking: the action modes start, and are invalidated,
 * at once with no classification.
 */
final class SelectionActionModeHelper {

    private final Editor mEditor;
    private final TextView mTextView;

    SelectionActionModeHelper(Editor editor) {
        mEditor = editor;
        mTextView = mEditor.getTextView();
    }

    public void startSelectionActionModeAsync(boolean adjustSelection) {
        startActionMode(Editor.TextActionMode.SELECTION);
    }

    public void startLinkActionModeAsync(int start, int end) {
        startActionMode(Editor.TextActionMode.TEXT_LINK);
    }

    public void invalidateActionModeAsync() {
        final ActionMode actionMode = mEditor.getTextActionMode();
        if (actionMode != null) {
            actionMode.invalidate();
        }
    }

    public void onTextChanged(int start, int end) {
    }

    public void onSelectionAction(int menuItemId, String actionLabel) {
    }

    public void onDestroyActionMode() {
    }

    /** No smart selection to reset: a tap goes on to place the cursor. */
    public boolean resetSelection(int textIndex) {
        return false;
    }

    public TextClassification getTextClassification() {
        return null;
    }

    private void startActionMode(int actionMode) {
        if (mEditor.startActionModeInternal(actionMode)) {
            final Editor.SelectionModifierCursorController controller =
                    mEditor.getSelectionController();
            if (controller != null
                    && (mTextView.isTextSelectable() || mTextView.isTextEditable())) {
                if (mTextView.showUIForTouchScreen()) {
                    controller.show();
                } else {
                    controller.hide();
                }
            }
        }
        mEditor.setRestartActionModeOnNextRefresh(false);
    }
}
