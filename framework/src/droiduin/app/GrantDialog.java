package droiduin.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Android's permission dialog (PermissionController's GrantPermissionsActivity as of Android
 * 12+): a rounded card with the group's icon, "Allow <b>App</b> to ...?", and one full-width
 * tonal button per answer, stacked. Drawn in the app's window as a dialog, in the system's
 * Material You colors (the user's accent when set) and night mode, not the app's theme.
 */
final class GrantDialog {
    private static final String TAG = "Permissions";

    /** The answer key, or null when the dialog was dismissed without one. */
    interface Answer {
        void onAnswer(String answer);
    }

    private GrantDialog() {}

    /** PermissionController's request messages, after "Allow <app> to ". */
    private static String action(String group) {
        return switch (group) {
            case "location" -> "access this device’s location";
            case "contacts" -> "access your contacts";
            case "calendar" -> "access your calendar";
            case "call_log" -> "access your phone call logs";
            case "phone" -> "make and manage phone calls";
            case "sms" -> "send and view SMS messages";
            case "camera" -> "take pictures and record video";
            case "microphone" -> "record audio";
            case "nearby_devices" ->
                    "find, connect to, and determine the relative position of nearby devices";
            case "body_sensors" -> "access sensor data about your vital signs";
            case "physical_activity" -> "access your physical activity";
            case "notifications" -> "send you notifications";
            case "storage" -> "access photos, media, and files on this device";
            default -> "use " + group;
        };
    }

    /** framework-res's {@code perm_group_*} drawable name for a group. */
    private static String icon(String group) {
        return switch (group) {
            case "phone" -> "perm_group_phone_calls";
            case "body_sensors" -> "perm_group_sensors";
            case "physical_activity" -> "perm_group_activity_recognition";
            case "notifications" -> "ic_notifications_alerted";
            default -> "perm_group_" + group;
        };
    }

    private static String label(String answer) {
        return switch (answer) {
            case Permissions.ALLOW -> "Allow";
            case Permissions.PRIVATE -> "Allow privately";
            default -> "Don’t allow";
        };
    }

    static void show(Activity activity, String group, String[] choices, Answer callback) {
        Resources res = activity.getResources();
        float dp = res.getDisplayMetrics().density;
        boolean night = (res.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        int surface = activity.getColor(night ? android.R.color.system_neutral1_800
                : android.R.color.system_neutral1_50);
        int onSurface = activity.getColor(night ? android.R.color.system_neutral1_50
                : android.R.color.system_neutral1_900);
        int secondary = activity.getColor(night ? android.R.color.system_neutral2_200
                : android.R.color.system_neutral2_700);
        int accent = activity.getColor(night ? android.R.color.system_accent1_200
                : android.R.color.system_accent1_600);
        int tonal = activity.getColor(night ? android.R.color.system_accent2_700
                : android.R.color.system_accent2_100);
        int onTonal = activity.getColor(night ? android.R.color.system_accent2_100
                : android.R.color.system_accent2_900);

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0));

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = Math.round(24 * dp);
        card.setPadding(pad, pad, pad, Math.round(18 * dp));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(surface);
        bg.setCornerRadius(28 * dp);
        card.setBackground(bg);

        int iconId = Resources.getSystem().getIdentifier(icon(group), "drawable", "android");
        if (iconId != 0) {
            try {
                Drawable d = activity.getDrawable(iconId).mutate();
                d.setTint(accent);
                ImageView iv = new ImageView(activity);
                iv.setImageDrawable(d);
                int size = Math.round(32 * dp);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
                lp.bottomMargin = Math.round(16 * dp);
                card.addView(iv, lp);
            } catch (RuntimeException e) {
                Log.w(TAG, "No icon for " + group + ": " + e);
            }
        }

        CharSequence app = activity.getApplicationInfo().loadLabel(activity.getPackageManager());
        SpannableStringBuilder text = new SpannableStringBuilder("Allow ");
        int start = text.length();
        text.append(app);
        text.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, text.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.append(" to ").append(action(group)).append('?');
        TextView message = new TextView(activity);
        message.setText(text);
        message.setTextColor(onSurface);
        message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        message.setGravity(Gravity.CENTER_HORIZONTAL);
        card.addView(message, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        if (java.util.Arrays.asList(choices).contains(Permissions.PRIVATE)) {
            TextView hint = new TextView(activity);
            hint.setText(switch (group) {
                case Permissions.LOCATION ->
                        "Allow privately: the app sees a place you pick in Droiduin Hub, not"
                                + " where you are.";
                case Permissions.STORAGE ->
                        "Allow privately: the app keeps its files to itself.";
                default -> "Allow privately: the app gets empty stand-in data, never yours.";
            });
            hint.setTextColor(secondary);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            hint.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Math.round(8 * dp);
            card.addView(hint, lp);
        }

        boolean[] answered = new boolean[1];
        int gap = Math.round(24 * dp);
        for (String choice : choices) {
            TextView button = new TextView(activity);
            button.setText(label(choice));
            button.setTextColor(onTonal);
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            button.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                    android.graphics.Typeface.NORMAL));
            button.setGravity(Gravity.CENTER);
            button.setClickable(true);
            button.setFocusable(true);
            GradientDrawable b = new GradientDrawable();
            b.setColor(tonal);
            b.setCornerRadius(20 * dp);
            button.setBackground(b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.round(48 * dp));
            lp.topMargin = gap;
            gap = Math.round(6 * dp);
            card.addView(button, lp);
            button.setOnClickListener((View v) -> {
                if (!answered[0]) {
                    answered[0] = true;
                    dialog.dismiss();
                    callback.onAnswer(choice);
                }
            });
        }
        dialog.setOnCancelListener(d -> {
            if (!answered[0]) {
                answered[0] = true;
                callback.onAnswer(null);
            }
        });
        dialog.setContentView(card);
        // As PermissionController's dialog: the window's width less margins, at most 560 dp.
        int width = Math.min(res.getDisplayMetrics().widthPixels - Math.round(32 * dp),
                Math.round(560 * dp));
        dialog.getWindow().setLayout(width, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        dialog.show();
        Log.i(TAG, "Asking for " + group + ": " + String.join(", ", choices));
    }
}
