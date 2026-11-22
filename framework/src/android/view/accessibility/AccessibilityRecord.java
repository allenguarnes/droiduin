// Field-backed records; the source is a view (and virtual descendant) of this process.
package android.view.accessibility;

public class AccessibilityRecord {
    public AccessibilityRecord() {

    }
    public AccessibilityRecord(android.view.accessibility.AccessibilityRecord p0) {
        init(p0);
    }
    private final java.util.ArrayList<CharSequence> mText = new java.util.ArrayList<>();
    private android.view.View mSourceView;
    private int mSourceVirtualId = AccessibilityNodeProvider.HOST_VIEW_ID;
    private int mAddedCount;
    private CharSequence mBeforeText;
    private boolean mChecked;
    private CharSequence mClassName;
    private CharSequence mContentDescription;
    private int mCurrentItemIndex;
    private boolean mEnabled;
    private int mFromIndex;
    private boolean mFullScreen;
    private int mItemCount;
    private int mMaxScrollX;
    private int mMaxScrollY;
    private android.os.Parcelable mParcelableData;
    private boolean mPassword;
    private int mRemovedCount;
    private int mScrollDeltaX;
    private int mScrollDeltaY;
    private int mScrollX;
    private int mScrollY;
    private boolean mScrollable;
    private int mToIndex;
    public int getAddedCount() {
        return mAddedCount;
    }
    public CharSequence getBeforeText() {
        return mBeforeText;
    }
    public CharSequence getClassName() {
        return mClassName;
    }
    public CharSequence getContentDescription() {
        return mContentDescription;
    }
    public int getCurrentItemIndex() {
        return mCurrentItemIndex;
    }
    public int getDisplayId() {
        return 0; // android.view.Display.DEFAULT_DISPLAY
    }
    public int getFromIndex() {
        return mFromIndex;
    }
    public int getItemCount() {
        return mItemCount;
    }
    public int getMaxScrollX() {
        return mMaxScrollX;
    }
    public int getMaxScrollY() {
        return mMaxScrollY;
    }
    public android.os.Parcelable getParcelableData() {
        return mParcelableData;
    }
    public int getRemovedCount() {
        return mRemovedCount;
    }
    public int getScrollDeltaX() {
        return mScrollDeltaX;
    }
    public int getScrollDeltaY() {
        return mScrollDeltaY;
    }
    public int getScrollX() {
        return mScrollX;
    }
    public int getScrollY() {
        return mScrollY;
    }
    public android.view.accessibility.AccessibilityNodeInfo getSource() {
        return AccessibilityNodeInfo.nodeFor(mSourceView, mSourceVirtualId);
    }
    public android.view.accessibility.AccessibilityNodeInfo getSource(int p0) {
        return getSource();
    }
    public java.util.List<java.lang.CharSequence> getText() {
        return mText;
    }
    public int getToIndex() {
        return mToIndex;
    }
    public int getWindowId() {
        return -1;
    }
    public boolean isChecked() {
        return mChecked;
    }
    public boolean isEnabled() {
        return mEnabled;
    }
    public boolean isFullScreen() {
        return mFullScreen;
    }
    public boolean isPassword() {
        return mPassword;
    }
    public boolean isScrollable() {
        return mScrollable;
    }
    @Deprecated public static android.view.accessibility.AccessibilityRecord obtain(android.view.accessibility.AccessibilityRecord p0) {
        return new AccessibilityRecord(p0);
    }
    @Deprecated public static android.view.accessibility.AccessibilityRecord obtain() {
        return new AccessibilityRecord();
    }
    @Deprecated public void recycle() {

    }
    public void setAddedCount(int p0) {
        mAddedCount = p0;
    }
    public void setBeforeText(CharSequence p0) {
        mBeforeText = p0;
    }
    public void setChecked(boolean p0) {
        mChecked = p0;
    }
    public void setClassName(CharSequence p0) {
        mClassName = p0;
    }
    public void setContentDescription(CharSequence p0) {
        mContentDescription = p0;
    }
    public void setCurrentItemIndex(int p0) {
        mCurrentItemIndex = p0;
    }
    public void setEnabled(boolean p0) {
        mEnabled = p0;
    }
    public void setFromIndex(int p0) {
        mFromIndex = p0;
    }
    public void setFullScreen(boolean p0) {
        mFullScreen = p0;
    }
    public void setItemCount(int p0) {
        mItemCount = p0;
    }
    public void setMaxScrollX(int p0) {
        mMaxScrollX = p0;
    }
    public void setMaxScrollY(int p0) {
        mMaxScrollY = p0;
    }
    public void setParcelableData(android.os.Parcelable p0) {
        mParcelableData = p0;
    }
    public void setPassword(boolean p0) {
        mPassword = p0;
    }
    public void setRemovedCount(int p0) {
        mRemovedCount = p0;
    }
    public void setScrollDeltaX(int p0) {
        mScrollDeltaX = p0;
    }
    public void setScrollDeltaY(int p0) {
        mScrollDeltaY = p0;
    }
    public void setScrollX(int p0) {
        mScrollX = p0;
    }
    public void setScrollY(int p0) {
        mScrollY = p0;
    }
    public void setScrollable(boolean p0) {
        mScrollable = p0;
    }
    public void setSource(android.view.View p0) {
        mSourceView = p0;
        mSourceVirtualId = AccessibilityNodeProvider.HOST_VIEW_ID;
    }
    public void setSource(android.view.View p0, int p1) {
        mSourceView = p0;
        mSourceVirtualId = p1;
    }
    public void setToIndex(int p0) {
        mToIndex = p0;
    }

    /** Copies {@code record}'s values into this record. */
    void init(AccessibilityRecord p0) {
        mText.clear();
        mText.addAll(p0.mText);
        mSourceView = p0.mSourceView;
        mSourceVirtualId = p0.mSourceVirtualId;
        mAddedCount = p0.mAddedCount;
        mBeforeText = p0.mBeforeText;
        mChecked = p0.mChecked;
        mClassName = p0.mClassName;
        mContentDescription = p0.mContentDescription;
        mCurrentItemIndex = p0.mCurrentItemIndex;
        mEnabled = p0.mEnabled;
        mFromIndex = p0.mFromIndex;
        mFullScreen = p0.mFullScreen;
        mItemCount = p0.mItemCount;
        mMaxScrollX = p0.mMaxScrollX;
        mMaxScrollY = p0.mMaxScrollY;
        mParcelableData = p0.mParcelableData;
        mPassword = p0.mPassword;
        mRemovedCount = p0.mRemovedCount;
        mScrollDeltaX = p0.mScrollDeltaX;
        mScrollDeltaY = p0.mScrollDeltaY;
        mScrollX = p0.mScrollX;
        mScrollY = p0.mScrollY;
        mScrollable = p0.mScrollable;
        mToIndex = p0.mToIndex;
    }

    /** The source's accessibility node id ({@code droiduin.a11y.NodeIds}), -1 for none. */
    @droiduin.Internal
    public long getSourceNodeId() {
        return droiduin.a11y.NodeIds.of(mSourceView, mSourceVirtualId);
    }
}
