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

// Derived from AOSP frameworks/base/core/java/android/view/DragEvent.java @ android-15.0.0_r36

package android.view;

import android.content.ClipData;
import android.content.ClipDescription;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * One step of a drag and drop operation, as delivered to {@link View#onDragEvent} and
 * {@link View.OnDragListener}. A value class here: no drag source starts drags yet
 * ({@link View#startDragAndDrop} returns false), so events come only from {@link #CREATOR}.
 * Drag surfaces and cross-app URI permissions are not carried.
 */
public class DragEvent implements Parcelable {
    public static final int ACTION_DRAG_STARTED = 1;
    public static final int ACTION_DRAG_LOCATION = 2;
    public static final int ACTION_DROP = 3;
    public static final int ACTION_DRAG_ENDED = 4;
    public static final int ACTION_DRAG_ENTERED = 5;
    public static final int ACTION_DRAG_EXITED = 6;

    private int mAction;
    private float mX, mY;
    private float mOffsetX, mOffsetY;
    private int mFlags;
    private ClipDescription mClipDescription;
    private ClipData mClipData;
    private Object mLocalState;
    private boolean mDragResult;

    DragEvent() {
    }

    /** The kind of step: one of the {@code ACTION_*} constants. */
    public int getAction() {
        return mAction;
    }

    /** The x position within the receiving view, for LOCATION and DROP. */
    public float getX() {
        return mX;
    }

    /** The y position within the receiving view, for LOCATION and DROP. */
    public float getY() {
        return mY;
    }

    /** The dragged data; only ACTION_DROP carries it. */
    public ClipData getClipData() {
        return mClipData;
    }

    /** The description of the dragged data; null for ACTION_DRAG_ENDED. */
    public ClipDescription getClipDescription() {
        return mClipDescription;
    }

    /** The {@code myLocalState} the drag was started with, within the starting app only. */
    public Object getLocalState() {
        return mLocalState;
    }

    /** For ACTION_DRAG_ENDED: whether the drop was accepted. */
    public boolean getResult() {
        return mDragResult;
    }

    @Override
    public String toString() {
        return "DragEvent{" + Integer.toHexString(System.identityHashCode(this))
                + " action=" + mAction + " @ (" + mX + ", " + mY + ") desc=" + mClipDescription
                + " data=" + mClipData + " local=" + mLocalState + " result=" + mDragResult
                + "}";
    }

    public int describeContents() {
        return 0;
    }

    /** AOSP's layout; the drag surface and permissions are always absent. */
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeInt(mAction);
        dest.writeFloat(mX);
        dest.writeFloat(mY);
        dest.writeFloat(mOffsetX);
        dest.writeFloat(mOffsetY);
        dest.writeInt(mFlags);
        dest.writeInt(mDragResult ? 1 : 0);
        if (mClipData == null) {
            dest.writeInt(0);
        } else {
            dest.writeInt(1);
            mClipData.writeToParcel(dest, flags);
        }
        if (mClipDescription == null) {
            dest.writeInt(0);
        } else {
            dest.writeInt(1);
            mClipDescription.writeToParcel(dest, flags);
        }
        dest.writeInt(0); // drag surface
        dest.writeInt(0); // drag and drop permissions
    }

    public static final Parcelable.Creator<DragEvent> CREATOR = new Parcelable.Creator<DragEvent>() {
        public DragEvent createFromParcel(Parcel in) {
            DragEvent event = new DragEvent();
            event.mAction = in.readInt();
            event.mX = in.readFloat();
            event.mY = in.readFloat();
            event.mOffsetX = in.readFloat();
            event.mOffsetY = in.readFloat();
            event.mFlags = in.readInt();
            event.mDragResult = (in.readInt() != 0);
            if (in.readInt() != 0) {
                event.mClipData = ClipData.CREATOR.createFromParcel(in);
            }
            if (in.readInt() != 0) {
                event.mClipDescription = ClipDescription.CREATOR.createFromParcel(in);
            }
            if (in.readInt() != 0) {
                throw new IllegalArgumentException("DragEvent drag surfaces are not supported");
            }
            if (in.readInt() != 0) {
                throw new IllegalArgumentException("DragEvent permissions are not supported");
            }
            return event;
        }

        public DragEvent[] newArray(int size) {
            return new DragEvent[size];
        }
    };
}
