package android.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.drawable.Drawable;
import android.os.Parcelable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import com.android.internal.view.menu.MenuBuilder;
import com.android.internal.view.menu.MenuItemImpl;
import com.android.internal.view.menu.MenuPopupHelper;
import com.android.internal.view.menu.MenuPresenter;
import com.android.internal.view.menu.MenuView;
import com.android.internal.view.menu.SubMenuBuilder;
import java.util.ArrayList;

/**
 * A lean equivalent of AOSP's {@code Toolbar}: from start to end a navigation button, a logo,
 * the title over the subtitle, custom children ({@link LayoutParams} gravity start, center or
 * end), then the menu's action items and an overflow button that opens the remaining items in
 * a popup ({@link MenuPopupHelper}, overflow only). Items are flagged as action items as
 * AOSP's {@code ActionMenuPresenter} does by count (always, then ifRoom up to the width
 * class's limit, one slot kept for the overflow), not by measured width. Action items show
 * their action view, else their icon, else their title. Content insets, title margins and text
 * appearances follow the style. Left-to-right only; action views never expand (no collapse
 * button).
 */
public class Toolbar extends ViewGroup {
    private static final String[] ATTRS = {
        "title", "subtitle", "titleTextAppearance", "subtitleTextAppearance", "navigationIcon",
        "navigationContentDescription", "logo", "logoDescription", "contentInsetStart",
        "contentInsetEnd", "contentInsetLeft", "contentInsetRight",
        "contentInsetStartWithNavigation", "contentInsetEndWithActions", "titleMargin",
        "titleMarginStart", "titleMarginEnd", "titleMarginTop", "titleMarginBottom",
        "popupTheme", "titleTextColor", "subtitleTextColor", "maxButtonHeight",
        "collapseIcon", "collapseContentDescription", "navigationButtonStyle",
    };
    private static droiduin.view.PrivateRes.Styleable sStyleable;

    private ImageButton mNavButton;
    private ImageView mLogoView;
    private TextView mTitleTextView;
    private TextView mSubtitleTextView;
    private ImageButton mOverflowButton;
    private final ArrayList<View> mActionViews = new ArrayList<>();

    private CharSequence mTitleText;
    private CharSequence mSubtitleText;
    private int mTitleTextAppearance;
    private int mSubtitleTextAppearance;
    private int mTitleTextColor;
    private int mSubtitleTextColor;
    private boolean mTitleColorSet;
    private boolean mSubtitleColorSet;
    private int mNavButtonStyle;
    private Drawable mOverflowIcon;
    private CharSequence mCollapseDescription;
    private Drawable mCollapseIcon;

    private int mInsetStart;
    private int mInsetEnd;
    private int mInsetLeft = Integer.MIN_VALUE;
    private int mInsetRight = Integer.MIN_VALUE;
    private int mInsetStartWithNav = Integer.MIN_VALUE;
    private int mInsetEndWithActions = Integer.MIN_VALUE;
    private int mTitleMarginStart;
    private int mTitleMarginEnd;
    private int mTitleMarginTop;
    private int mTitleMarginBottom;
    private int mMaxButtonHeight;
    private int mPopupTheme;

    private MenuBuilder mMenu;
    private final ActionPresenter mPresenter = new ActionPresenter();
    private MenuPopupHelper mOverflowPopup;
    private OnMenuItemClickListener mOnMenuItemClickListener;

    public Toolbar(Context context) {
        this(context, null);
    }

    public Toolbar(Context context, AttributeSet attrs) {
        this(context, attrs, android.R.attr.toolbarStyle);
    }

    public Toolbar(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs, defStyleAttr, 0);
    }

    public Toolbar(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        if (sStyleable == null) {
            sStyleable = droiduin.view.PrivateRes.styleable(context.getResources(), ATTRS);
        }
        final droiduin.view.PrivateRes.Styleable s = sStyleable;
        final TypedArray a = context.obtainStyledAttributes(attrs, s.ids, defStyleAttr,
                defStyleRes);
        try {
            mTitleTextAppearance = resourceId(a, s, "titleTextAppearance");
            mSubtitleTextAppearance = resourceId(a, s, "subtitleTextAppearance");
            mNavButtonStyle = resourceId(a, s, "navigationButtonStyle");
            mInsetStart = dimen(a, s, "contentInsetStart", 0);
            mInsetEnd = dimen(a, s, "contentInsetEnd", 0);
            mInsetLeft = dimen(a, s, "contentInsetLeft", Integer.MIN_VALUE);
            mInsetRight = dimen(a, s, "contentInsetRight", Integer.MIN_VALUE);
            mInsetStartWithNav = dimen(a, s, "contentInsetStartWithNavigation",
                    Integer.MIN_VALUE);
            mInsetEndWithActions = dimen(a, s, "contentInsetEndWithActions", Integer.MIN_VALUE);
            final int margin = dimen(a, s, "titleMargin", 0);
            mTitleMarginStart = dimen(a, s, "titleMarginStart", margin);
            mTitleMarginEnd = dimen(a, s, "titleMarginEnd", margin);
            mTitleMarginTop = dimen(a, s, "titleMarginTop", margin);
            mTitleMarginBottom = dimen(a, s, "titleMarginBottom", margin);
            mMaxButtonHeight = dimen(a, s, "maxButtonHeight", -1);
            mPopupTheme = resourceId(a, s, "popupTheme");
            mCollapseIcon = drawable(a, s, "collapseIcon");
            mCollapseDescription = text(a, s, "collapseContentDescription");
            final CharSequence title = text(a, s, "title");
            if (!TextUtils.isEmpty(title)) {
                setTitle(title);
            }
            final CharSequence subtitle = text(a, s, "subtitle");
            if (!TextUtils.isEmpty(subtitle)) {
                setSubtitle(subtitle);
            }
            final Drawable nav = drawable(a, s, "navigationIcon");
            if (nav != null) {
                setNavigationIcon(nav);
            }
            final CharSequence navDescription = text(a, s, "navigationContentDescription");
            if (!TextUtils.isEmpty(navDescription)) {
                setNavigationContentDescription(navDescription);
            }
            final Drawable logo = drawable(a, s, "logo");
            if (logo != null) {
                setLogo(logo);
            }
            final CharSequence logoDescription = text(a, s, "logoDescription");
            if (!TextUtils.isEmpty(logoDescription)) {
                setLogoDescription(logoDescription);
            }
            if (has(a, s, "titleTextColor")) {
                setTitleTextColor(a.getColor(s.index("titleTextColor"), 0xffffffff));
            }
            if (has(a, s, "subtitleTextColor")) {
                setSubtitleTextColor(a.getColor(s.index("subtitleTextColor"), 0xffffffff));
            }
        } finally {
            a.recycle();
        }
    }

    private static boolean has(TypedArray a, droiduin.view.PrivateRes.Styleable s, String n) {
        try {
            return a.hasValue(s.index(n));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static int resourceId(TypedArray a, droiduin.view.PrivateRes.Styleable s, String n) {
        return has(a, s, n) ? a.getResourceId(s.index(n), 0) : 0;
    }

    private static int dimen(TypedArray a, droiduin.view.PrivateRes.Styleable s, String n,
            int def) {
        return has(a, s, n) ? a.getDimensionPixelSize(s.index(n), def) : def;
    }

    private static Drawable drawable(TypedArray a, droiduin.view.PrivateRes.Styleable s,
            String n) {
        return has(a, s, n) ? a.getDrawable(s.index(n)) : null;
    }

    private static CharSequence text(TypedArray a, droiduin.view.PrivateRes.Styleable s,
            String n) {
        return has(a, s, n) ? a.getText(s.index(n)) : null;
    }

    // ---- title and subtitle ----

    public CharSequence getTitle() {
        return mTitleText;
    }

    public void setTitle(int resId) {
        setTitle(getContext().getText(resId));
    }

    public void setTitle(CharSequence title) {
        if (!TextUtils.isEmpty(title)) {
            if (mTitleTextView == null) {
                mTitleTextView = newTextView(mTitleTextAppearance, mTitleColorSet,
                        mTitleTextColor);
            }
            attach(mTitleTextView);
        } else if (mTitleTextView != null) {
            removeView(mTitleTextView);
        }
        if (mTitleTextView != null) {
            mTitleTextView.setText(title);
        }
        mTitleText = title;
    }

    public CharSequence getSubtitle() {
        return mSubtitleText;
    }

    public void setSubtitle(int resId) {
        setSubtitle(getContext().getText(resId));
    }

    public void setSubtitle(CharSequence subtitle) {
        if (!TextUtils.isEmpty(subtitle)) {
            if (mSubtitleTextView == null) {
                mSubtitleTextView = newTextView(mSubtitleTextAppearance, mSubtitleColorSet,
                        mSubtitleTextColor);
            }
            attach(mSubtitleTextView);
        } else if (mSubtitleTextView != null) {
            removeView(mSubtitleTextView);
        }
        if (mSubtitleTextView != null) {
            mSubtitleTextView.setText(subtitle);
        }
        mSubtitleText = subtitle;
    }

    private TextView newTextView(int appearance, boolean colorSet, int color) {
        final TextView tv = new TextView(getContext());
        tv.setSingleLine();
        tv.setEllipsize(TextUtils.TruncateAt.END);
        if (appearance != 0) {
            tv.setTextAppearance(appearance);
        }
        if (colorSet) {
            tv.setTextColor(color);
        }
        return tv;
    }

    public void setTitleTextAppearance(Context context, int resId) {
        mTitleTextAppearance = resId;
        if (mTitleTextView != null) {
            mTitleTextView.setTextAppearance(resId);
        }
    }

    public void setSubtitleTextAppearance(Context context, int resId) {
        mSubtitleTextAppearance = resId;
        if (mSubtitleTextView != null) {
            mSubtitleTextView.setTextAppearance(resId);
        }
    }

    public void setTitleTextColor(int color) {
        mTitleTextColor = color;
        mTitleColorSet = true;
        if (mTitleTextView != null) {
            mTitleTextView.setTextColor(color);
        }
    }

    public void setSubtitleTextColor(int color) {
        mSubtitleTextColor = color;
        mSubtitleColorSet = true;
        if (mSubtitleTextView != null) {
            mSubtitleTextView.setTextColor(color);
        }
    }

    public int getTitleMarginStart() {
        return mTitleMarginStart;
    }

    public void setTitleMarginStart(int margin) {
        mTitleMarginStart = margin;
        requestLayout();
    }

    public int getTitleMarginTop() {
        return mTitleMarginTop;
    }

    public void setTitleMarginTop(int margin) {
        mTitleMarginTop = margin;
        requestLayout();
    }

    public int getTitleMarginEnd() {
        return mTitleMarginEnd;
    }

    public void setTitleMarginEnd(int margin) {
        mTitleMarginEnd = margin;
        requestLayout();
    }

    public int getTitleMarginBottom() {
        return mTitleMarginBottom;
    }

    public void setTitleMarginBottom(int margin) {
        mTitleMarginBottom = margin;
        requestLayout();
    }

    public void setTitleMargin(int start, int top, int end, int bottom) {
        mTitleMarginStart = start;
        mTitleMarginTop = top;
        mTitleMarginEnd = end;
        mTitleMarginBottom = bottom;
        requestLayout();
    }

    // ---- navigation button and logo ----

    public Drawable getNavigationIcon() {
        return mNavButton != null ? mNavButton.getDrawable() : null;
    }

    public void setNavigationIcon(int resId) {
        setNavigationIcon(getContext().getDrawable(resId));
    }

    public void setNavigationIcon(Drawable icon) {
        if (icon != null) {
            ensureNavButton();
            attach(mNavButton);
        } else if (mNavButton != null) {
            removeView(mNavButton);
        }
        if (mNavButton != null) {
            mNavButton.setImageDrawable(icon);
        }
    }

    public CharSequence getNavigationContentDescription() {
        return mNavButton != null ? mNavButton.getContentDescription() : null;
    }

    public void setNavigationContentDescription(int resId) {
        setNavigationContentDescription(resId != 0 ? getContext().getText(resId) : null);
    }

    public void setNavigationContentDescription(CharSequence description) {
        if (!TextUtils.isEmpty(description)) {
            ensureNavButton();
        }
        if (mNavButton != null) {
            mNavButton.setContentDescription(description);
        }
    }

    public void setNavigationOnClickListener(View.OnClickListener listener) {
        ensureNavButton();
        mNavButton.setOnClickListener(listener);
    }

    private void ensureNavButton() {
        if (mNavButton == null) {
            mNavButton = new ImageButton(getContext(), null, 0, mNavButtonStyle);
        }
    }

    public Drawable getLogo() {
        return mLogoView != null ? mLogoView.getDrawable() : null;
    }

    public void setLogo(int resId) {
        setLogo(getContext().getDrawable(resId));
    }

    public void setLogo(Drawable drawable) {
        if (drawable != null) {
            if (mLogoView == null) {
                mLogoView = new ImageView(getContext());
            }
            attach(mLogoView);
        } else if (mLogoView != null) {
            removeView(mLogoView);
        }
        if (mLogoView != null) {
            mLogoView.setImageDrawable(drawable);
        }
    }

    public CharSequence getLogoDescription() {
        return mLogoView != null ? mLogoView.getContentDescription() : null;
    }

    public void setLogoDescription(int resId) {
        setLogoDescription(getContext().getText(resId));
    }

    public void setLogoDescription(CharSequence description) {
        if (!TextUtils.isEmpty(description) && mLogoView == null) {
            mLogoView = new ImageView(getContext());
        }
        if (mLogoView != null) {
            mLogoView.setContentDescription(description);
        }
    }

    public CharSequence getCollapseContentDescription() {
        return mCollapseDescription;
    }

    public void setCollapseContentDescription(int resId) {
        setCollapseContentDescription(resId != 0 ? getContext().getText(resId) : null);
    }

    public void setCollapseContentDescription(CharSequence description) {
        mCollapseDescription = description;
    }

    public Drawable getCollapseIcon() {
        return mCollapseIcon;
    }

    public void setCollapseIcon(int resId) {
        setCollapseIcon(getContext().getDrawable(resId));
    }

    public void setCollapseIcon(Drawable icon) {
        mCollapseIcon = icon;
    }

    /** Adds one of the toolbar's own views if it is not a child yet. */
    private void attach(View v) {
        if (v.getParent() == null) {
            addView(v, generateDefaultLayoutParams());
        }
    }

    private boolean isOwn(View v) {
        return v == mNavButton || v == mLogoView || v == mTitleTextView
                || v == mSubtitleTextView || v == mOverflowButton || mActionViews.contains(v);
    }

    // ---- content insets ----

    public int getContentInsetStart() {
        return mInsetStart;
    }

    public int getContentInsetEnd() {
        return mInsetEnd;
    }

    public void setContentInsetsRelative(int contentInsetStart, int contentInsetEnd) {
        mInsetStart = contentInsetStart;
        mInsetEnd = contentInsetEnd;
        requestLayout();
    }

    public int getContentInsetLeft() {
        return mInsetLeft != Integer.MIN_VALUE ? mInsetLeft : mInsetStart;
    }

    public int getContentInsetRight() {
        return mInsetRight != Integer.MIN_VALUE ? mInsetRight : mInsetEnd;
    }

    public void setContentInsetsAbsolute(int contentInsetLeft, int contentInsetRight) {
        mInsetLeft = contentInsetLeft;
        mInsetRight = contentInsetRight;
        requestLayout();
    }

    public int getContentInsetStartWithNavigation() {
        return mInsetStartWithNav != Integer.MIN_VALUE ? mInsetStartWithNav
                : getContentInsetStart();
    }

    public void setContentInsetStartWithNavigation(int insetStartWithNavigation) {
        mInsetStartWithNav = insetStartWithNavigation < 0 ? Integer.MIN_VALUE
                : insetStartWithNavigation;
        requestLayout();
    }

    public int getContentInsetEndWithActions() {
        return mInsetEndWithActions != Integer.MIN_VALUE ? mInsetEndWithActions
                : getContentInsetEnd();
    }

    public void setContentInsetEndWithActions(int insetEndWithActions) {
        mInsetEndWithActions = insetEndWithActions < 0 ? Integer.MIN_VALUE
                : insetEndWithActions;
        requestLayout();
    }

    public int getCurrentContentInsetStart() {
        return mNavButton != null && mNavButton.getParent() == this
                ? Math.max(getContentInsetLeft(), Math.max(mInsetStartWithNav, 0))
                : getContentInsetLeft();
    }

    public int getCurrentContentInsetEnd() {
        final boolean actions = !mActionViews.isEmpty()
                || (mOverflowButton != null && mOverflowButton.getParent() == this);
        return actions ? Math.max(getContentInsetRight(), Math.max(mInsetEndWithActions, 0))
                : getContentInsetRight();
    }

    public int getCurrentContentInsetLeft() {
        return getCurrentContentInsetStart();
    }

    public int getCurrentContentInsetRight() {
        return getCurrentContentInsetEnd();
    }

    // ---- menu ----

    public Menu getMenu() {
        if (mMenu == null) {
            mMenu = new MenuBuilder(getContext());
            mMenu.setCallback(new MenuBuilder.Callback() {
                @Override
                public boolean onMenuItemSelected(MenuBuilder menu, MenuItem item) {
                    return mOnMenuItemClickListener != null
                            && mOnMenuItemClickListener.onMenuItemClick(item);
                }

                @Override
                public void onMenuModeChange(MenuBuilder menu) {
                }
            });
            mMenu.addMenuPresenter(mPresenter, getContext());
        }
        return mMenu;
    }

    public void inflateMenu(int resId) {
        new android.view.MenuInflater(getContext()).inflate(resId, getMenu());
    }

    public void setOnMenuItemClickListener(OnMenuItemClickListener listener) {
        mOnMenuItemClickListener = listener;
    }

    public Drawable getOverflowIcon() {
        ensureOverflowButton();
        return mOverflowButton.getDrawable();
    }

    public void setOverflowIcon(Drawable icon) {
        ensureOverflowButton();
        mOverflowButton.setImageDrawable(icon);
    }

    public int getPopupTheme() {
        return mPopupTheme;
    }

    public void setPopupTheme(int resId) {
        mPopupTheme = resId;
    }

    public boolean showOverflowMenu() {
        if (mMenu == null || mOverflowButton == null || mOverflowButton.getParent() != this
                || isOverflowMenuShowing()) {
            return false;
        }
        final Context context = mPopupTheme != 0
                ? new ContextThemeWrapper(getContext(), mPopupTheme) : getContext();
        final MenuPopupHelper popup = new MenuPopupHelper(context, mMenu, mOverflowButton, true,
                droiduin.view.PrivateRes.id(getResources(), "attr", "actionOverflowMenuStyle"));
        popup.setGravity(Gravity.END);
        popup.setOnDismissListener(new PopupWindow.OnDismissListener() {
            @Override
            public void onDismiss() {
                mOverflowPopup = null;
            }
        });
        mOverflowPopup = popup;
        popup.show();
        return true;
    }

    public boolean hideOverflowMenu() {
        if (mOverflowPopup == null) {
            return false;
        }
        mOverflowPopup.dismiss();
        return true;
    }

    public boolean isOverflowMenuShowing() {
        return mOverflowPopup != null && mOverflowPopup.isShowing();
    }

    public void dismissPopupMenus() {
        hideOverflowMenu();
    }

    public boolean hasExpandedActionView() {
        return false;
    }

    public void collapseActionView() {
    }

    private void ensureOverflowButton() {
        if (mOverflowButton == null) {
            mOverflowButton = new ImageButton(getContext(), null,
                    android.R.attr.actionOverflowButtonStyle);
            mOverflowButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showOverflowMenu();
                }
            });
        }
    }

    /**
     * Flags action items (AOSP {@code ActionMenuPresenter.flagActionItems} by count) and turns
     * them into buttons; the overflow button shows while other visible items remain.
     */
    private final class ActionPresenter implements MenuPresenter {
        @Override
        public void initForMenu(Context context, MenuBuilder menu) {
        }

        @Override
        public MenuView getMenuView(ViewGroup root) {
            return null;
        }

        @Override
        public void updateMenuView(boolean cleared) {
            for (View v : mActionViews) {
                removeView(v);
            }
            mActionViews.clear();
            for (MenuItemImpl item : mMenu.getActionItems()) {
                final View v = actionView(item);
                mActionViews.add(v);
                if (v.getParent() instanceof ViewGroup parent) {
                    parent.removeView(v);
                }
                addView(v, generateDefaultLayoutParams());
            }
            if (!mMenu.getNonActionItems().isEmpty()) {
                ensureOverflowButton();
                attach(mOverflowButton);
            } else if (mOverflowButton != null) {
                removeView(mOverflowButton);
            }
            requestLayout();
        }

        @Override
        public void setCallback(Callback cb) {
        }

        @Override
        public boolean onSubMenuSelected(SubMenuBuilder subMenu) {
            if (!subMenu.hasVisibleItems()) {
                return false;
            }
            final View anchor = mOverflowButton != null && mOverflowButton.getParent() == Toolbar.this
                    ? mOverflowButton : Toolbar.this;
            final MenuPopupHelper popup = new MenuPopupHelper(getContext(), subMenu, anchor);
            popup.setGravity(Gravity.END);
            popup.show();
            return true;
        }

        @Override
        public void onCloseMenu(MenuBuilder menu, boolean allMenusAreClosing) {
        }

        @Override
        public boolean flagActionItems() {
            final ArrayList<MenuItemImpl> items = mMenu.getVisibleItems();
            int maxActions = maxActionButtons();
            int required = 0;
            int requested = 0;
            boolean overflow = false;
            for (MenuItemImpl item : items) {
                if (item.requiresActionButton()) {
                    required++;
                } else if (item.requestsActionButton()) {
                    requested++;
                } else {
                    overflow = true;
                }
            }
            if (overflow || required + requested > maxActions) {
                maxActions--;
            }
            maxActions -= required;
            for (MenuItemImpl item : items) {
                if (item.requiresActionButton()) {
                    item.setIsActionButton(true);
                } else if (item.requestsActionButton() && maxActions > 0) {
                    item.setIsActionButton(true);
                    maxActions--;
                } else {
                    item.setIsActionButton(false);
                }
            }
            return true;
        }

        @Override
        public boolean expandItemActionView(MenuBuilder menu, MenuItemImpl item) {
            return false;
        }

        @Override
        public boolean collapseItemActionView(MenuBuilder menu, MenuItemImpl item) {
            return false;
        }

        @Override
        public int getId() {
            return 0;
        }

        @Override
        public Parcelable onSaveInstanceState() {
            return null;
        }

        @Override
        public void onRestoreInstanceState(Parcelable state) {
        }
    }

    /** AOSP {@code ActionBarPolicy.getMaxActionButtons}: by the configuration's size class. */
    private int maxActionButtons() {
        final android.content.res.Configuration c = getResources().getConfiguration();
        final int w = c.screenWidthDp;
        final int h = c.screenHeightDp;
        if (c.smallestScreenWidthDp > 600 || w > 600 || (w > 960 && h > 720)
                || (w > 720 && h > 960)) {
            return 5;
        } else if (w >= 500 || (w > 640 && h > 480) || (w > 480 && h > 640)) {
            return 4;
        } else if (w >= 360) {
            return 3;
        }
        return 2;
    }

    /** The item's action view, else an icon button, else a text button (AOSP styles). */
    private View actionView(final MenuItemImpl item) {
        final View custom = item.getActionView();
        if (custom != null) {
            return custom;
        }
        final View v;
        final Drawable icon = item.getIcon();
        if (icon != null && !item.showsTextAsAction()) {
            final ImageButton b = new ImageButton(getContext(), null,
                    android.R.attr.actionButtonStyle);
            b.setImageDrawable(icon);
            b.setContentDescription(item.getContentDescription() != null
                    ? item.getContentDescription() : item.getTitle());
            v = b;
        } else {
            final TextView t = new TextView(getContext(), null, android.R.attr.actionButtonStyle);
            final TypedArray a = getContext().obtainStyledAttributes(new int[] {
                android.R.attr.actionMenuTextAppearance, android.R.attr.actionMenuTextColor,
            });
            final int appearance = a.getResourceId(0, 0);
            final ColorStateList color = a.getColorStateList(1);
            a.recycle();
            if (appearance != 0) {
                t.setTextAppearance(appearance);
            }
            if (color != null) {
                t.setTextColor(color);
            }
            t.setText(item.getTitle());
            t.setGravity(Gravity.CENTER);
            v = t;
        }
        v.setEnabled(item.isEnabled());
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                mMenu.performItemAction(item, 0);
            }
        });
        return v;
    }

    // ---- layout ----

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        final int specHeight = MeasureSpec.getSize(heightMeasureSpec);
        final int vPad = getPaddingTop() + getPaddingBottom();
        int maxChild = 0;
        final int count = getChildCount();
        // Buttons first, at most the content height (or maxButtonHeight); then the rest.
        final int content = heightMode == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE
                : specHeight - vPad;
        for (int i = 0; i < count; i++) {
            final View child = getChildAt(i);
            if (child.getVisibility() == GONE) {
                continue;
            }
            int childHeight = MeasureSpec.makeMeasureSpec(Math.max(0, content),
                    content == Integer.MAX_VALUE ? MeasureSpec.UNSPECIFIED
                            : MeasureSpec.AT_MOST);
            if (child == mNavButton || child == mOverflowButton || mActionViews.contains(child)) {
                int h = content == Integer.MAX_VALUE ? getMinimumHeight() - vPad : content;
                if (mMaxButtonHeight >= 0) {
                    h = Math.min(h, mMaxButtonHeight);
                }
                if (h > 0) {
                    childHeight = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY);
                }
            }
            final LayoutParams lp = child.getLayoutParams() instanceof LayoutParams l ? l : null;
            int childWidth = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec),
                    MeasureSpec.AT_MOST);
            if (lp != null && !isOwn(child)) {
                childWidth = getChildMeasureSpec(widthMeasureSpec,
                        getPaddingLeft() + getPaddingRight() + lp.leftMargin + lp.rightMargin,
                        lp.width);
                if (lp.height >= 0) {
                    childHeight = MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY);
                }
            }
            child.measure(childWidth, childHeight);
            int h = child.getMeasuredHeight();
            if (child == mTitleTextView || child == mSubtitleTextView) {
                h += mTitleMarginTop + mTitleMarginBottom;
            }
            maxChild = Math.max(maxChild, h);
        }
        int titleBlock = 0;
        if (mTitleTextView != null && mTitleTextView.getParent() == this) {
            titleBlock += mTitleTextView.getMeasuredHeight();
        }
        if (mSubtitleTextView != null && mSubtitleTextView.getParent() == this) {
            titleBlock += mSubtitleTextView.getMeasuredHeight();
        }
        maxChild = Math.max(maxChild, titleBlock + mTitleMarginTop + mTitleMarginBottom);
        final int width = resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec);
        final int height = resolveSize(Math.max(getSuggestedMinimumHeight(), maxChild + vPad),
                heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        final int width = r - l;
        final int height = b - t;
        final int top = getPaddingTop();
        final int bottom = height - getPaddingBottom();
        int left = getPaddingLeft();
        int right = width - getPaddingRight();
        if (mNavButton != null && mNavButton.getParent() == this) {
            left = layoutCentered(mNavButton, left, top, bottom);
        }
        if (mOverflowButton != null && mOverflowButton.getParent() == this) {
            right -= mOverflowButton.getMeasuredWidth();
            layoutCentered(mOverflowButton, right, top, bottom);
        }
        for (int i = mActionViews.size() - 1; i >= 0; i--) {
            final View v = mActionViews.get(i);
            right -= v.getMeasuredWidth();
            layoutCentered(v, right, top, bottom);
        }
        left = Math.max(left, getPaddingLeft() + getCurrentContentInsetStart());
        right = Math.min(right, width - getPaddingRight() - getCurrentContentInsetEnd());
        if (mLogoView != null && mLogoView.getParent() == this) {
            left = layoutCentered(mLogoView, left, top, bottom);
        }
        final boolean hasTitle = mTitleTextView != null && mTitleTextView.getParent() == this;
        final boolean hasSubtitle = mSubtitleTextView != null
                && mSubtitleTextView.getParent() == this;
        if (hasTitle || hasSubtitle) {
            final int titleHeight = hasTitle ? mTitleTextView.getMeasuredHeight() : 0;
            final int subtitleHeight = hasSubtitle ? mSubtitleTextView.getMeasuredHeight() : 0;
            final int start = left + mTitleMarginStart;
            final int avail = Math.max(0, right - mTitleMarginEnd - start);
            int y = top + mTitleMarginTop + (bottom - top - mTitleMarginTop - mTitleMarginBottom
                    - titleHeight - subtitleHeight) / 2;
            int end = start;
            if (hasTitle) {
                final int w = Math.min(avail, mTitleTextView.getMeasuredWidth());
                mTitleTextView.layout(start, y, start + w, y + titleHeight);
                y += titleHeight;
                end = Math.max(end, start + w);
            }
            if (hasSubtitle) {
                final int w = Math.min(avail, mSubtitleTextView.getMeasuredWidth());
                mSubtitleTextView.layout(start, y, start + w, y + subtitleHeight);
                end = Math.max(end, start + w);
            }
            left = end + mTitleMarginEnd;
        }
        // Custom children: start, end or centered in what is left; vertically centered.
        for (int i = 0; i < getChildCount(); i++) {
            final View child = getChildAt(i);
            if (child.getVisibility() == GONE || isOwn(child)) {
                continue;
            }
            final LayoutParams lp = (LayoutParams) child.getLayoutParams();
            final int w = Math.min(child.getMeasuredWidth(),
                    Math.max(0, right - left - lp.leftMargin - lp.rightMargin));
            final int h = child.getMeasuredHeight();
            final int y = top + (bottom - top - h) / 2;
            final int horizontal = Gravity.getAbsoluteGravity(lp.gravity, getLayoutDirection())
                    & Gravity.HORIZONTAL_GRAVITY_MASK;
            final int x;
            if (horizontal == Gravity.RIGHT) {
                x = right - lp.rightMargin - w;
                right = x - lp.leftMargin;
            } else if (horizontal == Gravity.CENTER_HORIZONTAL) {
                x = Math.max(left + lp.leftMargin, (width - w) / 2);
            } else {
                x = left + lp.leftMargin;
                left = x + w + lp.rightMargin;
            }
            child.layout(x, y, x + w, y + h);
        }
    }

    /** Lays {@code v} out at {@code x}, vertically centered; returns its right edge. */
    private static int layoutCentered(View v, int x, int top, int bottom) {
        final int w = v.getMeasuredWidth();
        final int h = v.getMeasuredHeight();
        final int y = top + (bottom - top - h) / 2;
        v.layout(x, y, x + w, y + h);
        return x + w;
    }

    @Override
    protected boolean checkLayoutParams(ViewGroup.LayoutParams p) {
        return p instanceof LayoutParams;
    }

    @Override
    protected LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    @Override
    public LayoutParams generateLayoutParams(AttributeSet attrs) {
        return new LayoutParams(getContext(), attrs);
    }

    @Override
    protected LayoutParams generateLayoutParams(ViewGroup.LayoutParams p) {
        if (p instanceof LayoutParams lp) {
            return new LayoutParams(lp);
        } else if (p instanceof android.app.ActionBar.LayoutParams lp) {
            return new LayoutParams(lp);
        } else if (p instanceof MarginLayoutParams lp) {
            return new LayoutParams(lp);
        }
        return new LayoutParams(p);
    }

    public static class LayoutParams extends android.app.ActionBar.LayoutParams {
        public LayoutParams(Context c, AttributeSet attrs) {
            super(c, attrs);
        }

        public LayoutParams(int width, int height) {
            super(width, height);
            this.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        }

        public LayoutParams(int width, int height, int gravity) {
            super(width, height);
            this.gravity = gravity;
        }

        public LayoutParams(int gravity) {
            this(WRAP_CONTENT, MATCH_PARENT, gravity);
        }

        public LayoutParams(LayoutParams source) {
            super(source);
        }

        public LayoutParams(android.app.ActionBar.LayoutParams source) {
            super(source);
        }

        public LayoutParams(MarginLayoutParams source) {
            super(source);
        }

        public LayoutParams(ViewGroup.LayoutParams source) {
            super(source);
        }
    }

    public static interface OnMenuItemClickListener {
        public boolean onMenuItemClick(MenuItem item);
    }
}
