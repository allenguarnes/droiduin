package android.widget;

/**
 * A push button: a {@link TextView} styled by the theme's {@code buttonStyle}, which makes
 * it clickable and focusable and sets its text appearance, gravity and minimum size.
 * Button backgrounds are drawables and are not drawn until Drawables are implemented.
 */
public class Button extends android.widget.TextView {
    public Button(android.content.Context context) {
        this(context, null);
    }

    public Button(android.content.Context context, android.util.AttributeSet attrs) {
        this(context, attrs, android.R.attr.buttonStyle);
    }

    public Button(android.content.Context context, android.util.AttributeSet attrs, int defStyleAttr) {
        this(context, attrs, defStyleAttr, 0);
    }

    public Button(android.content.Context context, android.util.AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return Button.class.getName();
    }
}
