/*
 * Copyright (C) 2007 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/com/android/internal/inputmethod/EditableInputConnection.java @ android-15.0.0_r36

package droiduin.view;

import android.text.Editable;
import android.text.method.KeyListener;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.widget.TextView;

/**
 * A {@link TextView}'s input connection (AOSP {@code EditableInputConnection}): edits its
 * {@link Editable}, inside the view's batch edits (balanced when the connection closes), and
 * hands editor actions, context menu items and meta key states to the view. Cursor updates
 * are accepted; the input method manager reads the cursor from the view's layout.
 */
public final class EditableInputConnection extends BaseInputConnection {
    private final TextView mTextView;
    /** Batch edits this connection opened; -1 once closed (later ends are ignored). */
    private int mBatchEditNesting;

    public EditableInputConnection(TextView view) {
        super(view, true);
        mTextView = view;
    }

    @Override
    public Editable getEditable() {
        return mTextView.getEditableText();
    }

    @Override
    public boolean beginBatchEdit() {
        if (mBatchEditNesting < 0) {
            return false;
        }
        mTextView.beginBatchEdit();
        mBatchEditNesting++;
        return true;
    }

    @Override
    public boolean endBatchEdit() {
        if (mBatchEditNesting <= 0) {
            return false;
        }
        mTextView.endBatchEdit();
        mBatchEditNesting--;
        return mBatchEditNesting > 0;
    }

    @Override
    public void closeConnection() {
        super.closeConnection();
        while (mBatchEditNesting > 0) {
            endBatchEdit();
        }
        mBatchEditNesting = -1;
    }

    @Override
    public boolean clearMetaKeyStates(int states) {
        final Editable content = getEditable();
        final KeyListener kl = mTextView.getKeyListener();
        if (content == null) {
            return false;
        }
        if (kl != null) {
            kl.clearMetaKeyState(mTextView, content, states);
        }
        return true;
    }

    @Override
    public boolean performEditorAction(int actionCode) {
        mTextView.onEditorAction(actionCode);
        return true;
    }

    @Override
    public boolean performContextMenuAction(int id) {
        mTextView.beginBatchEdit();
        mTextView.onTextContextMenuItem(id);
        mTextView.endBatchEdit();
        return true;
    }

    @Override
    public ExtractedText getExtractedText(ExtractedTextRequest request, int flags) {
        final ExtractedText et = new ExtractedText();
        return mTextView.extractText(request, et) ? et : null;
    }

    @Override
    public boolean requestCursorUpdates(int cursorUpdateMode) {
        return true;
    }
}
