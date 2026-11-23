package android.preference;

import android.content.res.Resources;

import droiduin.view.PrivateRes;

/**
 * The framework styleables of this package ({@code com.android.internal.R.styleable.*} in
 * AOSP, declared in framework-res's attrs.xml), resolved by attribute name once, when the
 * first preference class needs one.
 */
final class PreferenceRes {
    private PreferenceRes() {}

    static final PrivateRes.Styleable PREFERENCE = styleable("icon", "key", "title", "summary",
            "order", "fragment", "layout", "widgetLayout", "enabled", "selectable", "dependency",
            "persistent", "defaultValue", "shouldDisableView", "recycleEnabled",
            "singleLineTitle", "iconSpaceReserved");
    static final PrivateRes.Styleable CHECK_BOX_PREFERENCE = styleable("summaryOn",
            "summaryOff", "disableDependentsState");
    static final PrivateRes.Styleable SWITCH_PREFERENCE = styleable("summaryOn", "summaryOff",
            "switchTextOn", "switchTextOff", "disableDependentsState");
    static final PrivateRes.Styleable DIALOG_PREFERENCE = styleable("dialogTitle",
            "dialogMessage", "dialogIcon", "positiveButtonText", "negativeButtonText",
            "dialogLayout");
    static final PrivateRes.Styleable LIST_PREFERENCE = styleable("entries", "entryValues");
    static final PrivateRes.Styleable MULTI_SELECT_LIST_PREFERENCE = LIST_PREFERENCE;
    static final PrivateRes.Styleable PREFERENCE_ACTIVITY = styleable("layout", "headerLayout",
            "headerRemoveIconIfEmpty");
    static final PrivateRes.Styleable PREFERENCE_HEADER = styleable("id", "title", "summary",
            "breadCrumbTitle", "breadCrumbShortTitle", "icon", "fragment");
    static final PrivateRes.Styleable PREFERENCE_FRAGMENT = styleable("layout", "divider");
    static final PrivateRes.Styleable PREFERENCE_SCREEN = styleable("screenLayout", "divider");
    static final PrivateRes.Styleable PREFERENCE_FRAME_LAYOUT = styleable("borderTop",
            "borderBottom", "borderLeft", "borderRight");
    static final PrivateRes.Styleable PREFERENCE_FRAME_LAYOUT_LAYOUT =
            styleable("layout_removeBorders");
    static final PrivateRes.Styleable PREFERENCE_GROUP = styleable("orderingFromXml");
    static final PrivateRes.Styleable RINGTONE_PREFERENCE = styleable("ringtoneType",
            "showDefault", "showSilent");

    private static PrivateRes.Styleable styleable(String... names) {
        return PrivateRes.styleable(Resources.getSystem(), names);
    }
}
