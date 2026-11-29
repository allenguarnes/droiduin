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
// Derived from AOSP frameworks/base/core/java/android/view/autofill/AutofillValue.java @ android-15.0.0_r36
package android.view.autofill;

import static android.view.View.AUTOFILL_TYPE_DATE;
import static android.view.View.AUTOFILL_TYPE_LIST;
import static android.view.View.AUTOFILL_TYPE_TEXT;
import static android.view.View.AUTOFILL_TYPE_TOGGLE;

import android.os.Parcel;
import android.os.Parcelable;
import android.text.TextUtils;

import java.util.Objects;

/** A typed autofill value: text, toggle, list index or date. */
public final class AutofillValue implements Parcelable {
    private final int mType;
    private final Object mValue;

    private AutofillValue(int type, Object value) {
        mType = type;
        mValue = value;
    }

    private AutofillValue(Parcel parcel) {
        mType = parcel.readInt();
        switch (mType) {
            case AUTOFILL_TYPE_TEXT:
                mValue = TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(parcel);
                break;
            case AUTOFILL_TYPE_TOGGLE:
                mValue = parcel.readInt() != 0;
                break;
            case AUTOFILL_TYPE_LIST:
                mValue = parcel.readInt();
                break;
            case AUTOFILL_TYPE_DATE:
                mValue = parcel.readLong();
                break;
            default:
                throw new IllegalArgumentException("type=" + mType + " not valid");
        }
    }

    public CharSequence getTextValue() {
        checkType(isText());
        return (CharSequence) mValue;
    }

    public boolean isText() {
        return mType == AUTOFILL_TYPE_TEXT;
    }

    public boolean getToggleValue() {
        checkType(isToggle());
        return (Boolean) mValue;
    }

    public boolean isToggle() {
        return mType == AUTOFILL_TYPE_TOGGLE;
    }

    public int getListValue() {
        checkType(isList());
        return (Integer) mValue;
    }

    public boolean isList() {
        return mType == AUTOFILL_TYPE_LIST;
    }

    public long getDateValue() {
        checkType(isDate());
        return (Long) mValue;
    }

    public boolean isDate() {
        return mType == AUTOFILL_TYPE_DATE;
    }

    private void checkType(boolean ok) {
        if (!ok) {
            throw new IllegalStateException("value has the wrong type, type=" + mType);
        }
    }

    @Override
    public int hashCode() {
        return mType + mValue.hashCode();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || getClass() != obj.getClass()) return false;
        final AutofillValue other = (AutofillValue) obj;
        if (mType != other.mType) return false;
        return isText() ? mValue.toString().equals(other.mValue.toString())
                : Objects.equals(mValue, other.mValue);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeInt(mType);
        switch (mType) {
            case AUTOFILL_TYPE_TEXT:
                TextUtils.writeToParcel((CharSequence) mValue, parcel, flags);
                break;
            case AUTOFILL_TYPE_TOGGLE:
                parcel.writeInt((Boolean) mValue ? 1 : 0);
                break;
            case AUTOFILL_TYPE_LIST:
                parcel.writeInt((Integer) mValue);
                break;
            case AUTOFILL_TYPE_DATE:
                parcel.writeLong((Long) mValue);
                break;
        }
    }

    public static final Parcelable.Creator<AutofillValue> CREATOR =
            new Parcelable.Creator<AutofillValue>() {
        @Override
        public AutofillValue createFromParcel(Parcel source) {
            return new AutofillValue(source);
        }

        @Override
        public AutofillValue[] newArray(int size) {
            return new AutofillValue[size];
        }
    };

    public static AutofillValue forText(CharSequence value) {
        // AOSP copies the text (trimNoCopySpans): an editor's text changes after this.
        return value == null ? null : new AutofillValue(AUTOFILL_TYPE_TEXT,
                value instanceof android.text.Editable ? value.toString() : value);
    }

    public static AutofillValue forToggle(boolean value) {
        return new AutofillValue(AUTOFILL_TYPE_TOGGLE, value);
    }

    public static AutofillValue forList(int value) {
        return new AutofillValue(AUTOFILL_TYPE_LIST, value);
    }

    public static AutofillValue forDate(long value) {
        return new AutofillValue(AUTOFILL_TYPE_DATE, value);
    }
}
