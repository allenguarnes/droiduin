/*
 * Copyright (C) 2021 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/view/RoundedCorner.java @ android-15.0.0_r36

package android.view;

import android.graphics.Point;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * A rounded corner of a display: its position, radius and the center of its circle. A desktop
 * window reports none ({@link WindowInsets#getRoundedCorner} and {@link Display#getRoundedCorner}
 * answer null, as AOSP on a display without rounded corners); instances come from the app.
 */
public final class RoundedCorner implements Parcelable {
    public static final int POSITION_TOP_LEFT = 0;
    public static final int POSITION_TOP_RIGHT = 1;
    public static final int POSITION_BOTTOM_RIGHT = 2;
    public static final int POSITION_BOTTOM_LEFT = 3;

    private final int mPosition;
    private final int mRadius;
    private final Point mCenter;

    public RoundedCorner(int position, int radius, int centerX, int centerY) {
        mPosition = position;
        mRadius = radius;
        mCenter = new Point(centerX, centerY);
    }

    public int getPosition() {
        return mPosition;
    }

    public int getRadius() {
        return mRadius;
    }

    public Point getCenter() {
        return new Point(mCenter);
    }

    private static String getPositionString(int position) {
        switch (position) {
            case POSITION_TOP_LEFT:
                return "TopLeft";
            case POSITION_TOP_RIGHT:
                return "TopRight";
            case POSITION_BOTTOM_RIGHT:
                return "BottomRight";
            case POSITION_BOTTOM_LEFT:
                return "BottomLeft";
            default:
                return "Invalid";
        }
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) {
            return true;
        }
        if (o instanceof RoundedCorner r) {
            return mPosition == r.mPosition && mRadius == r.mRadius
                    && mCenter.equals(r.mCenter);
        }
        return false;
    }

    @Override
    public int hashCode() {
        int result = 0;
        result = 31 * result + mPosition;
        result = 31 * result + mRadius;
        result = 31 * result + mCenter.hashCode();
        return result;
    }

    @Override
    public String toString() {
        return "RoundedCorner{"
                + "position=" + getPositionString(mPosition)
                + ", radius=" + mRadius
                + ", center=" + mCenter
                + '}';
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeInt(mPosition);
        out.writeInt(mRadius);
        out.writeInt(mCenter.x);
        out.writeInt(mCenter.y);
    }

    public static final Creator<RoundedCorner> CREATOR = new Creator<RoundedCorner>() {
        @Override
        public RoundedCorner createFromParcel(Parcel in) {
            return new RoundedCorner(in.readInt(), in.readInt(), in.readInt(), in.readInt());
        }

        @Override
        public RoundedCorner[] newArray(int size) {
            return new RoundedCorner[size];
        }
    };
}
