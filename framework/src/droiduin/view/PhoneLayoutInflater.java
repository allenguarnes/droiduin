package droiduin.view;

import android.content.Context;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;

import java.util.HashSet;

/**
 * The framework's LayoutInflater (AOSP {@code PhoneLayoutInflater}): unqualified tags try
 * {@code android.widget.}, {@code android.webkit.} and {@code android.app.} before
 * {@code android.view.}. Unlike AOSP, a prefix that failed for a tag is remembered, so tags
 * like {@code View} do not throw three ClassNotFoundExceptions on every inflation.
 */
public final class PhoneLayoutInflater extends LayoutInflater {
    private static final String[] sClassPrefixList = {
        "android.widget.",
        "android.webkit.",
        "android.app."
    };
    /** Fully qualified names known not to exist; one app per process, so one class loader. */
    private static final HashSet<String> sMissing = new HashSet<>();

    public PhoneLayoutInflater(Context context) {
        super(context);
    }

    private PhoneLayoutInflater(LayoutInflater original, Context newContext) {
        super(original, newContext);
    }

    @Override
    protected View onCreateView(String name, AttributeSet attrs) throws ClassNotFoundException {
        for (String prefix : sClassPrefixList) {
            final String fullName = prefix + name;
            synchronized (sMissing) {
                if (sMissing.contains(fullName)) {
                    continue;
                }
            }
            try {
                View view = createView(name, prefix, attrs);
                if (view != null) {
                    return view;
                }
            } catch (ClassNotFoundException e) {
                synchronized (sMissing) {
                    sMissing.add(fullName);
                }
            }
        }
        return super.onCreateView(name, attrs);
    }

    @Override
    public LayoutInflater cloneInContext(Context newContext) {
        return new PhoneLayoutInflater(this, newContext);
    }
}
