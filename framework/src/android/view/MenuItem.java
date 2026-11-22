/*
 * Copyright (C) 2006 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/view/MenuItem.java @ android-15.0.0_r36
package android.view;

/**
 * A menu item. The default methods are AOSP's: an implementation without shortcut modifiers
 * takes only Ctrl shortcuts, and one without tooltips, descriptions or icon tints ignores them.
 */
public interface MenuItem {
    public static final int SHOW_AS_ACTION_ALWAYS = 2;
    public static final int SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW = 8;
    public static final int SHOW_AS_ACTION_IF_ROOM = 1;
    public static final int SHOW_AS_ACTION_NEVER = 0;
    public static final int SHOW_AS_ACTION_WITH_TEXT = 4;
    public boolean collapseActionView();
    public boolean expandActionView();
    public android.view.ActionProvider getActionProvider();
    public android.view.View getActionView();
    public default int getAlphabeticModifiers() {
        return KeyEvent.META_CTRL_ON;
    }
    public char getAlphabeticShortcut();
    public default CharSequence getContentDescription() {
        return null;
    }
    public int getGroupId();
    public android.graphics.drawable.Drawable getIcon();
    public default android.graphics.BlendMode getIconTintBlendMode() {
        android.graphics.PorterDuff.Mode mode = getIconTintMode();
        if (mode == null) {
            return null;
        }
        // PorterDuff's ADD and MULTIPLY are BlendMode's PLUS and MODULATE; the rest share names.
        switch (mode) {
            case ADD:
                return android.graphics.BlendMode.PLUS;
            case MULTIPLY:
                return android.graphics.BlendMode.MODULATE;
            default:
                return android.graphics.BlendMode.valueOf(mode.name());
        }
    }
    public default android.content.res.ColorStateList getIconTintList() {
        return null;
    }
    public default android.graphics.PorterDuff.Mode getIconTintMode() {
        return null;
    }
    public android.content.Intent getIntent();
    public int getItemId();
    public android.view.ContextMenu.ContextMenuInfo getMenuInfo();
    public default int getNumericModifiers() {
        return KeyEvent.META_CTRL_ON;
    }
    public char getNumericShortcut();
    public int getOrder();
    public android.view.SubMenu getSubMenu();
    public CharSequence getTitle();
    public CharSequence getTitleCondensed();
    public default CharSequence getTooltipText() {
        return null;
    }
    public boolean hasSubMenu();
    public boolean isActionViewExpanded();
    public boolean isCheckable();
    public boolean isChecked();
    public boolean isEnabled();
    public boolean isVisible();
    public android.view.MenuItem setActionProvider(android.view.ActionProvider p0);
    public android.view.MenuItem setActionView(android.view.View p0);
    public android.view.MenuItem setActionView(int p0);
    public android.view.MenuItem setAlphabeticShortcut(char p0);
    public default android.view.MenuItem setAlphabeticShortcut(char p0, int p1) {
        if ((p1 & Menu.SUPPORTED_MODIFIERS_MASK) == KeyEvent.META_CTRL_ON) {
            return setAlphabeticShortcut(p0);
        }
        return this;
    }
    public android.view.MenuItem setCheckable(boolean p0);
    public android.view.MenuItem setChecked(boolean p0);
    public default android.view.MenuItem setContentDescription(CharSequence p0) {
        return this;
    }
    public android.view.MenuItem setEnabled(boolean p0);
    public android.view.MenuItem setIcon(android.graphics.drawable.Drawable p0);
    public android.view.MenuItem setIcon(int p0);
    public default android.view.MenuItem setIconTintBlendMode(android.graphics.BlendMode p0) {
        if (p0 == null) {
            return this;
        }
        switch (p0) {
            case PLUS:
                return setIconTintMode(android.graphics.PorterDuff.Mode.ADD);
            case MODULATE:
                return setIconTintMode(android.graphics.PorterDuff.Mode.MULTIPLY);
            default:
                try {
                    return setIconTintMode(android.graphics.PorterDuff.Mode.valueOf(p0.name()));
                } catch (IllegalArgumentException e) {
                    return this; // no PorterDuff equivalent
                }
        }
    }
    public default android.view.MenuItem setIconTintList(android.content.res.ColorStateList p0) {
        return this;
    }
    public default android.view.MenuItem setIconTintMode(android.graphics.PorterDuff.Mode p0) {
        return this;
    }
    public android.view.MenuItem setIntent(android.content.Intent p0);
    public android.view.MenuItem setNumericShortcut(char p0);
    public default android.view.MenuItem setNumericShortcut(char p0, int p1) {
        if ((p1 & Menu.SUPPORTED_MODIFIERS_MASK) == KeyEvent.META_CTRL_ON) {
            return setNumericShortcut(p0);
        }
        return this;
    }
    public android.view.MenuItem setOnActionExpandListener(android.view.MenuItem.OnActionExpandListener p0);
    public android.view.MenuItem setOnMenuItemClickListener(android.view.MenuItem.OnMenuItemClickListener p0);
    public android.view.MenuItem setShortcut(char p0, char p1);
    public default android.view.MenuItem setShortcut(char p0, char p1, int p2, int p3) {
        if ((p3 & Menu.SUPPORTED_MODIFIERS_MASK) == KeyEvent.META_CTRL_ON
                && (p2 & Menu.SUPPORTED_MODIFIERS_MASK) == KeyEvent.META_CTRL_ON) {
            return setShortcut(p0, p1);
        }
        return this;
    }
    public void setShowAsAction(int p0);
    public android.view.MenuItem setShowAsActionFlags(int p0);
    public android.view.MenuItem setTitle(CharSequence p0);
    public android.view.MenuItem setTitle(int p0);
    public android.view.MenuItem setTitleCondensed(CharSequence p0);
    public default android.view.MenuItem setTooltipText(CharSequence p0) {
        return this;
    }
    public android.view.MenuItem setVisible(boolean p0);
    public static interface OnActionExpandListener {
        public boolean onMenuItemActionCollapse(android.view.MenuItem p0);
        public boolean onMenuItemActionExpand(android.view.MenuItem p0);
    }
    public static interface OnMenuItemClickListener {
        public boolean onMenuItemClick(android.view.MenuItem p0);
    }
}
