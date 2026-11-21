package com.example.calc;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * The calculator's state machine, independent of views: an entry being typed, an
 * accumulator with a pending operator, and the expression line above the result.
 * Operators chain left to right ({@code 2 + 3 × 4 =} is 20, as on a pocket calculator).
 * Arithmetic is exact {@link BigDecimal}; division keeps 34 significant digits, and results
 * are shown rounded to 15. Division by zero shows "Error" until the next key.
 */
final class Calculator {
    static final char ADD = '+';
    static final char SUBTRACT = '−';
    static final char MULTIPLY = '×';
    static final char DIVIDE = '÷';
    static final String ERROR = "Error";

    private static final int MAX_DIGITS = 15;
    private static final MathContext DISPLAY = new MathContext(MAX_DIGITS, RoundingMode.HALF_UP);

    /** The number being typed or shown, as text ("0", "12.", "-3"). */
    private String mEntry = "0";
    /** True while digits extend {@link #mEntry}; false once it shows a result or operand. */
    private boolean mTyping;
    private BigDecimal mAccumulator;
    private char mOperator;
    private String mExpression = "";
    private boolean mError;

    String display() {
        return mError ? ERROR : mEntry;
    }

    String expression() {
        return mExpression;
    }

    void clear() {
        mEntry = "0";
        mTyping = false;
        mAccumulator = null;
        mOperator = 0;
        mExpression = "";
        mError = false;
    }

    void digit(char d) {
        startEntry();
        if (mEntry.equals("0")) {
            mEntry = String.valueOf(d);
        } else if (mEntry.equals("-0")) {
            mEntry = "-" + d;
        } else if (digitCount(mEntry) < MAX_DIGITS) {
            mEntry += d;
        }
    }

    void point() {
        startEntry();
        if (mEntry.indexOf('.') < 0) {
            mEntry += '.';
        }
    }

    /** Begins a new entry after a result or an operator; a result alone starts over. */
    private void startEntry() {
        if (mError) {
            clear();
        }
        if (!mTyping) {
            if (mOperator == 0) {
                mAccumulator = null;
                mExpression = "";
            }
            mEntry = "0";
            mTyping = true;
        }
    }

    void backspace() {
        if (mError) {
            clear();
            return;
        }
        if (!mTyping) {
            // A result can't be edited; Backspace clears the expression it came from.
            if (mOperator == 0) {
                mExpression = "";
            }
            return;
        }
        mEntry = mEntry.substring(0, mEntry.length() - 1);
        if (mEntry.isEmpty() || mEntry.equals("-")) {
            mEntry = "0";
        }
    }

    void negate() {
        if (mError) {
            return;
        }
        if (!mTyping && mOperator != 0) {
            // After an operator: start a negative operand.
            mEntry = "-0";
            mTyping = true;
        } else if (mEntry.startsWith("-")) {
            mEntry = mEntry.substring(1);
        } else if (!isZero(mEntry)) {
            mEntry = "-" + mEntry;
        }
    }

    /** {@code a + b%} and {@code a − b%} take b percent of a; otherwise b / 100. */
    void percent() {
        if (mError) {
            return;
        }
        BigDecimal value = new BigDecimal(mEntry).movePointLeft(2);
        if (mAccumulator != null && (mOperator == ADD || mOperator == SUBTRACT)) {
            value = mAccumulator.multiply(value);
        }
        mEntry = format(value);
        mTyping = false;
    }

    void operator(char op) {
        if (mError) {
            return;
        }
        if (mOperator != 0 && mTyping) {
            // Chained: apply the pending operator first.
            BigDecimal result = apply(mAccumulator, mOperator, new BigDecimal(mEntry));
            if (result == null) {
                fail(format(mAccumulator) + " " + mOperator + " " + mEntry);
                return;
            }
            mAccumulator = round(result);
        } else if (mOperator == 0) {
            mAccumulator = new BigDecimal(mEntry);
        }
        // With an operator and no new entry, the new operator replaces it.
        mOperator = op;
        mTyping = false;
        mEntry = format(mAccumulator);
        mExpression = mEntry + " " + op;
    }

    void equals() {
        if (mError || mOperator == 0) {
            return;
        }
        final BigDecimal operand = new BigDecimal(mEntry);
        final String expression = format(mAccumulator) + " " + mOperator + " " + format(operand);
        final BigDecimal result = apply(mAccumulator, mOperator, operand);
        if (result == null) {
            fail(expression);
            return;
        }
        mExpression = expression + " =";
        mEntry = format(result);
        mAccumulator = null;
        mOperator = 0;
        mTyping = false;
    }

    private void fail(String expression) {
        mExpression = expression + " =";
        mError = true;
        mAccumulator = null;
        mOperator = 0;
        mTyping = false;
    }

    /** {@code a op b}; null for division by zero. */
    private static BigDecimal apply(BigDecimal a, char op, BigDecimal b) {
        switch (op) {
            case ADD:
                return a.add(b);
            case SUBTRACT:
                return a.subtract(b);
            case MULTIPLY:
                return a.multiply(b);
            case DIVIDE:
                return b.signum() == 0 ? null : a.divide(b, MathContext.DECIMAL128);
            default:
                throw new IllegalArgumentException("operator " + op);
        }
    }

    private static BigDecimal round(BigDecimal v) {
        return v.round(DISPLAY);
    }

    /** At most 15 significant digits, no trailing zeros, scientific when very large or small. */
    static String format(BigDecimal v) {
        BigDecimal r = round(v).stripTrailingZeros();
        if (r.signum() == 0) {
            return "0";
        }
        int exponent = r.precision() - r.scale() - 1; // of the leading digit
        if (exponent >= MAX_DIGITS || exponent < -8) {
            return r.toString().replace("E+", "E");
        }
        return r.toPlainString();
    }

    private static boolean isZero(String entry) {
        return new BigDecimal(entry).signum() == 0;
    }

    private static int digitCount(String entry) {
        int n = 0;
        for (int i = 0; i < entry.length(); i++) {
            if (Character.isDigit(entry.charAt(i))) {
                n++;
            }
        }
        return n;
    }
}
