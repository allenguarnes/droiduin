package com.android.internal.util;

/** The argument and state checks of Android's internal {@code Preconditions} that ports use. */
public final class Preconditions {
    private Preconditions() {}

    public static void checkArgument(boolean expression) {
        if (!expression) {
            throw new IllegalArgumentException();
        }
    }

    public static void checkArgument(boolean expression, Object errorMessage) {
        if (!expression) {
            throw new IllegalArgumentException(String.valueOf(errorMessage));
        }
    }

    public static void checkState(boolean expression) {
        if (!expression) {
            throw new IllegalStateException();
        }
    }

    public static void checkState(boolean expression, String errorMessage) {
        if (!expression) {
            throw new IllegalStateException(errorMessage);
        }
    }

    public static <T> T checkNotNull(T reference) {
        if (reference == null) {
            throw new NullPointerException();
        }
        return reference;
    }

    public static <T> T checkNotNull(T reference, Object errorMessage) {
        if (reference == null) {
            throw new NullPointerException(String.valueOf(errorMessage));
        }
        return reference;
    }

    public static int checkArgumentNonnegative(int value) {
        if (value < 0) {
            throw new IllegalArgumentException();
        }
        return value;
    }

    public static int checkArgumentNonnegative(int value, String errorMessage) {
        if (value < 0) {
            throw new IllegalArgumentException(errorMessage);
        }
        return value;
    }

    public static int checkArgumentInRange(int value, int lower, int upper, String valueName) {
        if (value < lower || value > upper) {
            throw new IllegalArgumentException(String.format("%s is out of range of [%d, %d] (too %s)",
                    valueName, lower, upper, value < lower ? "low" : "high"));
        }
        return value;
    }

    /** AOSP: {@code string} when it is neither null nor empty. */
    public static <T extends CharSequence> T checkStringNotEmpty(final T string) {
        if (android.text.TextUtils.isEmpty(string)) {
            throw new IllegalArgumentException();
        }
        return string;
    }

    /** AOSP: {@code value} when neither it nor any element is null. */
    public static <T> T[] checkArrayElementsNotNull(final T[] value, final String valueName) {
        if (value == null) {
            throw new NullPointerException(valueName + " must not be null");
        }
        for (int i = 0; i < value.length; ++i) {
            if (value[i] == null) {
                throw new NullPointerException(
                        String.format(java.util.Locale.US, "%s[%d] must not be null", valueName, i));
            }
        }
        return value;
    }

    /** AOSP: {@code string} when it is neither null nor empty. */
    public static <T extends CharSequence> T checkStringNotEmpty(final T string,
            final Object errorMessage) {
        if (android.text.TextUtils.isEmpty(string)) {
            throw new IllegalArgumentException(String.valueOf(errorMessage));
        }
        return string;
    }

    /** AOSP: {@code value} when neither it nor any element is null. */
    public static <C extends java.util.Collection<T>, T> C checkCollectionElementsNotNull(
            final C value, final String valueName) {
        if (value == null) {
            throw new NullPointerException(valueName + " must not be null");
        }
        long ctr = 0;
        for (T elem : value) {
            if (elem == null) {
                throw new NullPointerException(String.format(java.util.Locale.US,
                        "%s[%d] must not be null", valueName, ctr));
            }
            ++ctr;
        }
        return value;
    }

    /** AOSP: {@code value} when it is neither null nor empty. */
    public static <T> java.util.Collection<T> checkCollectionNotEmpty(
            final java.util.Collection<T> value, final String valueName) {
        if (value == null) {
            throw new NullPointerException(valueName + " must not be null");
        }
        if (value.isEmpty()) {
            throw new IllegalArgumentException(valueName + " is empty");
        }
        return value;
    }
}
