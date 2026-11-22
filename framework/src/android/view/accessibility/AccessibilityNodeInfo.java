// Field-backed nodes of this process's views; other nodes are referred to by view and
// virtual descendant id (AccessibilityNodeProvider), and built again when asked for.
package android.view.accessibility;

public class AccessibilityNodeInfo implements android.os.Parcelable {
    private static final int ACTION_TYPE_MASK = 0xFF000000;
    private final java.util.ArrayList<AccessibilityAction> mActions = new java.util.ArrayList<>();
    private final java.util.ArrayList<Ref> mChildren = new java.util.ArrayList<>();
    private final java.util.ArrayList<Ref> mLabeledBy = new java.util.ArrayList<>();
    private Ref mSource;
    private Ref mParent;
    private Ref mLabelFor;
    private android.view.View mTraversalBefore;
    private android.view.View mTraversalAfter;
    private final android.graphics.Rect mBoundsInParent = new android.graphics.Rect();
    private final android.graphics.Rect mBoundsInScreen = new android.graphics.Rect();
    private final android.graphics.Rect mBoundsInWindow = new android.graphics.Rect();
    private int mTextSelectionStart = -1;
    private int mTextSelectionEnd = -1;
    private android.os.Bundle mExtras;

    /** A node: a view, and a virtual descendant of it or {@code HOST_VIEW_ID}. */
    private static final class Ref {
        final android.view.View view;
        final int virtualId;

        Ref(android.view.View view, int virtualId) {
            this.view = view;
            this.virtualId = virtualId;
        }

        static Ref of(android.view.View view, int virtualId) {
            return view != null ? new Ref(view, virtualId) : null;
        }

        boolean is(android.view.View v, int id) {
            return view == v && virtualId == id;
        }

        long nodeId() {
            return droiduin.a11y.NodeIds.of(view, virtualId);
        }
    }

    /** The node of {@code view} or its virtual descendant {@code virtualId}, or null. */
    @droiduin.Internal
    public static AccessibilityNodeInfo nodeFor(android.view.View view, int virtualId) {
        if (view == null) {
            return null;
        }
        if (virtualId == AccessibilityNodeProvider.HOST_VIEW_ID) {
            return view.createAccessibilityNodeInfo();
        }
        final AccessibilityNodeProvider provider = view.getAccessibilityNodeProvider();
        return provider != null ? provider.createAccessibilityNodeInfo(virtualId) : null;
    }

    private static AccessibilityNodeInfo nodeFor(Ref ref) {
        return ref != null ? nodeFor(ref.view, ref.virtualId) : null;
    }

    private static long nodeId(Ref ref) {
        return ref != null ? ref.nodeId() : -1;
    }

    private static boolean removeRef(java.util.ArrayList<Ref> refs, android.view.View v, int id) {
        for (int i = 0; i < refs.size(); i++) {
            if (refs.get(i).is(v, id)) {
                refs.remove(i);
                return true;
            }
        }
        return false;
    }

    /** The node id ({@code droiduin.a11y.NodeIds}) of this node's source; -1 for none. */
    @droiduin.Internal
    public long getSourceNodeId() {
        return nodeId(mSource);
    }

    /** The node id of the parent set here; -1 for none. */
    @droiduin.Internal
    public long getParentNodeId() {
        return nodeId(mParent);
    }

    /** The node id of child {@code index}. */
    @droiduin.Internal
    public long getChildNodeId(int index) {
        return nodeId(mChildren.get(index));
    }

    /** The node id of the first label of this node; -1 for none. */
    @droiduin.Internal
    public long getLabeledByNodeId() {
        return mLabeledBy.isEmpty() ? -1 : nodeId(mLabeledBy.get(0));
    }

    /** The node id of the node this one labels; -1 for none. */
    @droiduin.Internal
    public long getLabelForNodeId() {
        return nodeId(mLabelFor);
    }

    public static final int ACTION_ACCESSIBILITY_FOCUS = 64;
    public static final String ACTION_ARGUMENT_COLUMN_INT = "android.view.accessibility.action.ARGUMENT_COLUMN_INT";
    public static final String ACTION_ARGUMENT_DIRECTION_INT = "android.view.accessibility.action.ARGUMENT_DIRECTION_INT";
    public static final String ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN = "ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN";
    public static final String ACTION_ARGUMENT_HTML_ELEMENT_STRING = "ACTION_ARGUMENT_HTML_ELEMENT_STRING";
    public static final String ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT = "ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT";
    public static final String ACTION_ARGUMENT_MOVE_WINDOW_X = "ACTION_ARGUMENT_MOVE_WINDOW_X";
    public static final String ACTION_ARGUMENT_MOVE_WINDOW_Y = "ACTION_ARGUMENT_MOVE_WINDOW_Y";
    public static final String ACTION_ARGUMENT_PRESS_AND_HOLD_DURATION_MILLIS_INT = "android.view.accessibility.action.ARGUMENT_PRESS_AND_HOLD_DURATION_MILLIS_INT";
    public static final String ACTION_ARGUMENT_PROGRESS_VALUE = "android.view.accessibility.action.ARGUMENT_PROGRESS_VALUE";
    public static final String ACTION_ARGUMENT_ROW_INT = "android.view.accessibility.action.ARGUMENT_ROW_INT";
    public static final String ACTION_ARGUMENT_SCROLL_AMOUNT_FLOAT = "android.view.accessibility.action.ARGUMENT_SCROLL_AMOUNT_FLOAT";
    public static final String ACTION_ARGUMENT_SELECTION_END_INT = "ACTION_ARGUMENT_SELECTION_END_INT";
    public static final String ACTION_ARGUMENT_SELECTION_START_INT = "ACTION_ARGUMENT_SELECTION_START_INT";
    public static final String ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE = "ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE";
    public static final int ACTION_CLEAR_ACCESSIBILITY_FOCUS = 128;
    public static final int ACTION_CLEAR_FOCUS = 2;
    public static final int ACTION_CLEAR_SELECTION = 8;
    public static final int ACTION_CLICK = 16;
    public static final int ACTION_COLLAPSE = 524288;
    public static final int ACTION_COPY = 16384;
    public static final int ACTION_CUT = 65536;
    public static final int ACTION_DISMISS = 1048576;
    public static final int ACTION_EXPAND = 262144;
    public static final int ACTION_FOCUS = 1;
    public static final int ACTION_LONG_CLICK = 32;
    public static final int ACTION_NEXT_AT_MOVEMENT_GRANULARITY = 256;
    public static final int ACTION_NEXT_HTML_ELEMENT = 1024;
    public static final int ACTION_PASTE = 32768;
    public static final int ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY = 512;
    public static final int ACTION_PREVIOUS_HTML_ELEMENT = 2048;
    public static final int ACTION_SCROLL_BACKWARD = 8192;
    public static final int ACTION_SCROLL_FORWARD = 4096;
    public static final int ACTION_SELECT = 4;
    public static final int ACTION_SET_SELECTION = 131072;
    public static final int ACTION_SET_TEXT = 2097152;
    public static final int CHECKED_STATE_FALSE = 0;
    public static final int CHECKED_STATE_PARTIAL = 2;
    public static final int CHECKED_STATE_TRUE = 1;
    public static final android.os.Parcelable.Creator<android.view.accessibility.AccessibilityNodeInfo> CREATOR =
            new android.os.Parcelable.Creator<AccessibilityNodeInfo>() {
                @Override
                public AccessibilityNodeInfo createFromParcel(android.os.Parcel in) {
                    AccessibilityNodeInfo n = new AccessibilityNodeInfo();
                    n.setText(android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in));
                    n.setClassName(
                            android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in));
                    return n;
                }

                @Override
                public AccessibilityNodeInfo[] newArray(int size) {
                    return new AccessibilityNodeInfo[size];
                }
            };
    public static final int EXPANDED_STATE_COLLAPSED = 1;
    public static final int EXPANDED_STATE_FULL = 3;
    public static final int EXPANDED_STATE_PARTIAL = 2;
    public static final int EXPANDED_STATE_UNDEFINED = 0;
    public static final String EXTRA_DATA_RENDERING_INFO_KEY = "android.view.accessibility.extra.DATA_RENDERING_INFO_KEY";
    public static final String EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH = "android.view.accessibility.extra.DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH";
    public static final int EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_MAX_LENGTH = 20000;
    public static final String EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX = "android.view.accessibility.extra.DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX";
    public static final String EXTRA_DATA_TEXT_CHARACTER_LOCATION_IN_WINDOW_KEY = "android.view.accessibility.extra.DATA_TEXT_CHARACTER_LOCATION_IN_WINDOW_KEY";
    public static final String EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY = "android.view.accessibility.extra.DATA_TEXT_CHARACTER_LOCATION_KEY";
    public static final int FLAG_PREFETCH_ANCESTORS = 1;
    public static final int FLAG_PREFETCH_DESCENDANTS_BREADTH_FIRST = 16;
    public static final int FLAG_PREFETCH_DESCENDANTS_DEPTH_FIRST = 8;
    public static final int FLAG_PREFETCH_DESCENDANTS_HYBRID = 4;
    public static final int FLAG_PREFETCH_SIBLINGS = 2;
    public static final int FLAG_PREFETCH_UNINTERRUPTIBLE = 32;
    public static final int FOCUS_ACCESSIBILITY = 2;
    public static final int FOCUS_INPUT = 1;
    public static final int MAX_NUMBER_OF_PREFETCHED_NODES = 50;
    public static final int MOVEMENT_GRANULARITY_CHARACTER = 1;
    public static final int MOVEMENT_GRANULARITY_LINE = 4;
    public static final int MOVEMENT_GRANULARITY_PAGE = 16;
    public static final int MOVEMENT_GRANULARITY_PARAGRAPH = 8;
    public static final int MOVEMENT_GRANULARITY_WORD = 2;
    public AccessibilityNodeInfo() {
    }
    public AccessibilityNodeInfo(android.view.View p0) {
        setSource(p0);
    }
    public AccessibilityNodeInfo(android.view.View p0, int p1) {
        setSource(p0, p1);
    }
    public AccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo p0) {
        mActions.addAll(p0.mActions);
        mChildren.addAll(p0.mChildren);
        mLabeledBy.addAll(p0.mLabeledBy);
        mSource = p0.mSource;
        mParent = p0.mParent;
        mLabelFor = p0.mLabelFor;
        mTraversalBefore = p0.mTraversalBefore;
        mTraversalAfter = p0.mTraversalAfter;
        mBoundsInParent.set(p0.mBoundsInParent);
        mBoundsInScreen.set(p0.mBoundsInScreen);
        mBoundsInWindow.set(p0.mBoundsInWindow);
        mTextSelectionStart = p0.mTextSelectionStart;
        mTextSelectionEnd = p0.mTextSelectionEnd;
        mExtras = p0.mExtras != null ? new android.os.Bundle(p0.mExtras) : null;
        copyFields(p0);
    }
    private boolean mAccessibilityDataSensitive;
    private boolean mAccessibilityFocused;
    private java.util.List<java.lang.String> mAvailableExtraData;
    private boolean mCanOpenPopup;
    private boolean mCheckable;
    private int mChecked;
    private CharSequence mClassName;
    private boolean mClickable;
    private android.view.accessibility.AccessibilityNodeInfo.CollectionInfo mCollectionInfo;
    private android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo mCollectionItemInfo;
    private CharSequence mContainerTitle;
    private CharSequence mContentDescription;
    private boolean mContentInvalid;
    private boolean mContextClickable;
    private boolean mDismissable;
    private int mDrawingOrder;
    private boolean mEditable;
    private boolean mEnabled;
    private CharSequence mError;
    private int mExpandedState;
    private boolean mFieldRequired;
    private boolean mFocusable;
    private boolean mFocused;
    private boolean mGranularScrollingSupported;
    private boolean mHeading;
    private CharSequence mHintText;
    private boolean mImportantForAccessibility;
    private int mInputType;
    private int mLiveRegion;
    private boolean mLongClickable;
    private int mMaxTextLength;
    private java.time.Duration mMinDurationBetweenContentChanges;
    private int mMovementGranularities;
    private boolean mMultiLine;
    private CharSequence mPackageName;
    private CharSequence mPaneTitle;
    private boolean mPassword;
    private android.view.accessibility.AccessibilityNodeInfo.RangeInfo mRangeInfo;
    private boolean mRequestInitialAccessibilityFocus;
    private boolean mScreenReaderFocusable;
    private boolean mScrollable;
    private boolean mSelected;
    private boolean mShowingHintText;
    private CharSequence mStateDescription;
    private CharSequence mSupplementalDescription;
    private CharSequence mText;
    private boolean mTextEntryKey;
    private boolean mTextSelectable;
    private CharSequence mTooltipText;
    private android.view.accessibility.AccessibilityNodeInfo.TouchDelegateInfo mTouchDelegateInfo;
    private String mUniqueId;
    private String mViewIdResourceName;
    private boolean mVisibleToUser;
    public void addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("Cannot add a null action");
        }
        mActions.remove(p0);
        mActions.add(p0);
    }
    @Deprecated public void addAction(int p0) {
        if ((p0 & ACTION_TYPE_MASK) != 0) {
            throw new IllegalArgumentException("Action is not a combination of the standard actions: " + p0);
        }
        for (int bit = 1; bit != 0 && bit <= p0; bit <<= 1) {
            if ((p0 & bit) != 0) {
                addAction(AccessibilityAction.forStandardId(bit));
            }
        }
    }
    public void addChild(android.view.View p0) {
        addChild(p0, AccessibilityNodeProvider.HOST_VIEW_ID);
    }
    public void addChild(android.view.View p0, int p1) {
        mChildren.add(new Ref(p0, p1));
    }
    public void addLabeledBy(android.view.View p0) {
        addLabeledBy(p0, AccessibilityNodeProvider.HOST_VIEW_ID);
    }
    public void addLabeledBy(android.view.View p0, int p1) {
        mLabeledBy.add(new Ref(p0, p1));
    }
    public boolean canOpenPopup() {
        return mCanOpenPopup;
    }
    public int describeContents() {
        return 0;
    }
    public java.util.List<android.view.accessibility.AccessibilityNodeInfo> findAccessibilityNodeInfosByText(String p0) {
        return java.util.Collections.emptyList(); // no accessibility service connection
    }
    public java.util.List<android.view.accessibility.AccessibilityNodeInfo> findAccessibilityNodeInfosByViewId(String p0) {
        return java.util.Collections.emptyList();
    }
    public android.view.accessibility.AccessibilityNodeInfo findFocus(int p0) {
        return null;
    }
    public android.view.accessibility.AccessibilityNodeInfo focusSearch(int p0) {
        return null;
    }
    public java.util.List<android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction> getActionList() {
        return java.util.Collections.unmodifiableList(mActions);
    }
    @Deprecated public int getActions() {
        int actions = 0;
        for (AccessibilityAction a : mActions) {
            if (AccessibilityAction.isStandardId(a.getId())) {
                actions |= a.getId();
            }
        }
        return actions;
    }
    public java.util.List<java.lang.String> getAvailableExtraData() {
        return mAvailableExtraData;
    }
    @Deprecated public void getBoundsInParent(android.graphics.Rect p0) {
        p0.set(mBoundsInParent);
    }
    public void getBoundsInScreen(android.graphics.Rect p0) {
        p0.set(mBoundsInScreen);
    }
    public void getBoundsInWindow(android.graphics.Rect p0) {
        p0.set(mBoundsInWindow);
    }
    public int getChecked() {
        return mChecked;
    }
    public android.view.accessibility.AccessibilityNodeInfo getChild(int p0) {
        return nodeFor(mChildren.get(p0));
    }
    public android.view.accessibility.AccessibilityNodeInfo getChild(int p0, int p1) {
        return getChild(p0);
    }
    public int getChildCount() {
        return mChildren.size();
    }
    public CharSequence getClassName() {
        return mClassName;
    }
    public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo getCollectionInfo() {
        return mCollectionInfo;
    }
    public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo getCollectionItemInfo() {
        return mCollectionItemInfo;
    }
    public CharSequence getContainerTitle() {
        return mContainerTitle;
    }
    public CharSequence getContentDescription() {
        return mContentDescription;
    }
    public int getDrawingOrder() {
        return mDrawingOrder;
    }
    public CharSequence getError() {
        return mError;
    }
    public int getExpandedState() {
        return mExpandedState;
    }
    public android.view.accessibility.AccessibilityNodeInfo.ExtraRenderingInfo getExtraRenderingInfo() {
        return null;
    }
    public android.os.Bundle getExtras() {
        if (mExtras == null) {
            mExtras = new android.os.Bundle();
        }
        return mExtras;
    }
    public CharSequence getHintText() {
        return mHintText;
    }
    public int getInputType() {
        return mInputType;
    }
    @Deprecated public android.view.accessibility.AccessibilityNodeInfo getLabelFor() {
        return nodeFor(mLabelFor);
    }
    @Deprecated public android.view.accessibility.AccessibilityNodeInfo getLabeledBy() {
        return mLabeledBy.isEmpty() ? null : nodeFor(mLabeledBy.get(0));
    }
    public java.util.List<android.view.accessibility.AccessibilityNodeInfo> getLabeledByList() {
        java.util.ArrayList<AccessibilityNodeInfo> list = new java.util.ArrayList<>();
        for (Ref ref : mLabeledBy) {
            list.add(nodeFor(ref));
        }
        return list;
    }
    public int getLiveRegion() {
        return mLiveRegion;
    }
    public int getMaxTextLength() {
        return mMaxTextLength;
    }
    public java.time.Duration getMinDurationBetweenContentChanges() {
        return mMinDurationBetweenContentChanges;
    }
    public int getMovementGranularities() {
        return mMovementGranularities;
    }
    public CharSequence getPackageName() {
        return mPackageName;
    }
    public CharSequence getPaneTitle() {
        return mPaneTitle;
    }
    public android.view.accessibility.AccessibilityNodeInfo getParent() {
        return nodeFor(mParent);
    }
    public android.view.accessibility.AccessibilityNodeInfo getParent(int p0) {
        return getParent();
    }
    public android.view.accessibility.AccessibilityNodeInfo.RangeInfo getRangeInfo() {
        return mRangeInfo;
    }
    public CharSequence getStateDescription() {
        return mStateDescription;
    }
    public CharSequence getSupplementalDescription() {
        return mSupplementalDescription;
    }
    public CharSequence getText() {
        return mText;
    }
    public int getTextSelectionEnd() {
        return mTextSelectionEnd;
    }
    public int getTextSelectionStart() {
        return mTextSelectionStart;
    }
    public CharSequence getTooltipText() {
        return mTooltipText;
    }
    public android.view.accessibility.AccessibilityNodeInfo.TouchDelegateInfo getTouchDelegateInfo() {
        return mTouchDelegateInfo;
    }
    public android.view.accessibility.AccessibilityNodeInfo getTraversalAfter() {
        return nodeFor(mTraversalAfter, AccessibilityNodeProvider.HOST_VIEW_ID);
    }
    public android.view.accessibility.AccessibilityNodeInfo getTraversalBefore() {
        return nodeFor(mTraversalBefore, AccessibilityNodeProvider.HOST_VIEW_ID);
    }
    public String getUniqueId() {
        return mUniqueId;
    }
    public String getViewIdResourceName() {
        return mViewIdResourceName;
    }
    public android.view.accessibility.AccessibilityWindowInfo getWindow() {
        return null;
    }
    public int getWindowId() {
        return -1;
    }
    public boolean hasRequestInitialAccessibilityFocus() {
        return mRequestInitialAccessibilityFocus;
    }
    public boolean isAccessibilityDataSensitive() {
        return mAccessibilityDataSensitive;
    }
    public boolean isAccessibilityFocused() {
        return mAccessibilityFocused;
    }
    public boolean isCheckable() {
        return mCheckable;
    }
    @Deprecated public boolean isChecked() {
        return mChecked == CHECKED_STATE_TRUE;
    }
    public boolean isClickable() {
        return mClickable;
    }
    public boolean isContentInvalid() {
        return mContentInvalid;
    }
    public boolean isContextClickable() {
        return mContextClickable;
    }
    public boolean isDismissable() {
        return mDismissable;
    }
    public boolean isEditable() {
        return mEditable;
    }
    public boolean isEnabled() {
        return mEnabled;
    }
    public boolean isFieldRequired() {
        return mFieldRequired;
    }
    public boolean isFocusable() {
        return mFocusable;
    }
    public boolean isFocused() {
        return mFocused;
    }
    public boolean isGranularScrollingSupported() {
        return mGranularScrollingSupported;
    }
    public boolean isHeading() {
        return mHeading;
    }
    public boolean isImportantForAccessibility() {
        return mImportantForAccessibility;
    }
    public boolean isLongClickable() {
        return mLongClickable;
    }
    public boolean isMultiLine() {
        return mMultiLine;
    }
    public boolean isPassword() {
        return mPassword;
    }
    public boolean isScreenReaderFocusable() {
        return mScreenReaderFocusable;
    }
    public boolean isScrollable() {
        return mScrollable;
    }
    public boolean isSelected() {
        return mSelected;
    }
    public boolean isShowingHintText() {
        return mShowingHintText;
    }
    public boolean isTextEntryKey() {
        return mTextEntryKey;
    }
    public boolean isTextSelectable() {
        return mTextSelectable;
    }
    public boolean isVisibleToUser() {
        return mVisibleToUser;
    }
    @Deprecated public static android.view.accessibility.AccessibilityNodeInfo obtain(android.view.View p0) {
        return new AccessibilityNodeInfo(p0);
    }
    @Deprecated public static android.view.accessibility.AccessibilityNodeInfo obtain(android.view.View p0, int p1) {
        return new AccessibilityNodeInfo(p0, p1);
    }
    @Deprecated public static android.view.accessibility.AccessibilityNodeInfo obtain() {
        return new AccessibilityNodeInfo();
    }
    @Deprecated public static android.view.accessibility.AccessibilityNodeInfo obtain(android.view.accessibility.AccessibilityNodeInfo p0) {
        return new AccessibilityNodeInfo(p0);
    }
    public boolean performAction(int p0) {
        return performAction(p0, null);
    }
    public boolean performAction(int p0, android.os.Bundle p1) {
        // In process: the source view performs it, as the accessibility service would ask.
        if (mSource == null) {
            return false;
        }
        if (mSource.virtualId == AccessibilityNodeProvider.HOST_VIEW_ID) {
            return mSource.view.performAccessibilityAction(p0, p1);
        }
        final AccessibilityNodeProvider provider = mSource.view.getAccessibilityNodeProvider();
        return provider != null && provider.performAction(mSource.virtualId, p0, p1);
    }
    @Deprecated public void recycle() {
    }
    public boolean refresh() {
        return mSource != null;
    }
    public boolean refreshWithExtraData(String p0, android.os.Bundle p1) {
        return refresh();
    }
    @Deprecated public void removeAction(int p0) {
        for (int bit = 1; bit != 0 && bit <= p0; bit <<= 1) {
            if ((p0 & bit) != 0) {
                removeAction(AccessibilityAction.forStandardId(bit));
            }
        }
    }
    public boolean removeAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction p0) {
        return mActions.remove(p0);
    }
    public boolean removeChild(android.view.View p0) {
        return removeRef(mChildren, p0, AccessibilityNodeProvider.HOST_VIEW_ID);
    }
    public boolean removeChild(android.view.View p0, int p1) {
        return removeRef(mChildren, p0, p1);
    }
    public boolean removeLabeledBy(android.view.View p0) {
        return removeRef(mLabeledBy, p0, AccessibilityNodeProvider.HOST_VIEW_ID);
    }
    public boolean removeLabeledBy(android.view.View p0, int p1) {
        return removeRef(mLabeledBy, p0, p1);
    }
    public void setAccessibilityDataSensitive(boolean p0) {
        mAccessibilityDataSensitive = p0;
    }
    public void setAccessibilityFocused(boolean p0) {
        mAccessibilityFocused = p0;
    }
    public void setAvailableExtraData(java.util.List<java.lang.String> p0) {
        mAvailableExtraData = p0;
    }
    @Deprecated public void setBoundsInParent(android.graphics.Rect p0) {
        mBoundsInParent.set(p0);
    }
    public void setBoundsInScreen(android.graphics.Rect p0) {
        mBoundsInScreen.set(p0);
    }
    public void setBoundsInWindow(android.graphics.Rect p0) {
        mBoundsInWindow.set(p0);
    }
    public void setCanOpenPopup(boolean p0) {
        mCanOpenPopup = p0;
    }
    public void setCheckable(boolean p0) {
        mCheckable = p0;
    }
    @Deprecated public void setChecked(boolean p0) {
        mChecked = p0 ? CHECKED_STATE_TRUE : CHECKED_STATE_FALSE;
    }
    public void setChecked(int p0) {
        mChecked = p0;
    }
    public void setClassName(CharSequence p0) {
        mClassName = p0;
    }
    public void setClickable(boolean p0) {
        mClickable = p0;
    }
    public void setCollectionInfo(android.view.accessibility.AccessibilityNodeInfo.CollectionInfo p0) {
        mCollectionInfo = p0;
    }
    public void setCollectionItemInfo(android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo p0) {
        mCollectionItemInfo = p0;
    }
    public void setContainerTitle(CharSequence p0) {
        mContainerTitle = p0;
    }
    public void setContentDescription(CharSequence p0) {
        mContentDescription = p0;
    }
    public void setContentInvalid(boolean p0) {
        mContentInvalid = p0;
    }
    public void setContextClickable(boolean p0) {
        mContextClickable = p0;
    }
    public void setDismissable(boolean p0) {
        mDismissable = p0;
    }
    public void setDrawingOrder(int p0) {
        mDrawingOrder = p0;
    }
    public void setEditable(boolean p0) {
        mEditable = p0;
    }
    public void setEnabled(boolean p0) {
        mEnabled = p0;
    }
    public void setError(CharSequence p0) {
        mError = p0;
    }
    public void setExpandedState(int p0) {
        mExpandedState = p0;
    }
    public void setFieldRequired(boolean p0) {
        mFieldRequired = p0;
    }
    public void setFocusable(boolean p0) {
        mFocusable = p0;
    }
    public void setFocused(boolean p0) {
        mFocused = p0;
    }
    public void setGranularScrollingSupported(boolean p0) {
        mGranularScrollingSupported = p0;
    }
    public void setHeading(boolean p0) {
        mHeading = p0;
    }
    public void setHintText(CharSequence p0) {
        mHintText = p0;
    }
    public void setImportantForAccessibility(boolean p0) {
        mImportantForAccessibility = p0;
    }
    public void setInputType(int p0) {
        mInputType = p0;
    }
    @Deprecated public void setLabelFor(android.view.View p0) {
        mLabelFor = Ref.of(p0, AccessibilityNodeProvider.HOST_VIEW_ID);
    }
    @Deprecated public void setLabelFor(android.view.View p0, int p1) {
        mLabelFor = Ref.of(p0, p1);
    }
    @Deprecated public void setLabeledBy(android.view.View p0) {
        setLabeledBy(p0, AccessibilityNodeProvider.HOST_VIEW_ID);
    }
    @Deprecated public void setLabeledBy(android.view.View p0, int p1) {
        mLabeledBy.clear();
        if (p0 != null) {
            mLabeledBy.add(new Ref(p0, p1));
        }
    }
    public void setLiveRegion(int p0) {
        mLiveRegion = p0;
    }
    public void setLongClickable(boolean p0) {
        mLongClickable = p0;
    }
    public void setMaxTextLength(int p0) {
        mMaxTextLength = p0;
    }
    public void setMinDurationBetweenContentChanges(java.time.Duration p0) {
        mMinDurationBetweenContentChanges = p0;
    }
    public void setMovementGranularities(int p0) {
        mMovementGranularities = p0;
    }
    public void setMultiLine(boolean p0) {
        mMultiLine = p0;
    }
    public void setPackageName(CharSequence p0) {
        mPackageName = p0;
    }
    public void setPaneTitle(CharSequence p0) {
        mPaneTitle = p0;
    }
    public void setParent(android.view.View p0) {
        mParent = Ref.of(p0, AccessibilityNodeProvider.HOST_VIEW_ID);
    }
    public void setParent(android.view.View p0, int p1) {
        mParent = Ref.of(p0, p1);
    }
    public void setPassword(boolean p0) {
        mPassword = p0;
    }
    public void setQueryFromAppProcessEnabled(android.view.View p0, boolean p1) {
    }
    public void setRangeInfo(android.view.accessibility.AccessibilityNodeInfo.RangeInfo p0) {
        mRangeInfo = p0;
    }
    public void setRequestInitialAccessibilityFocus(boolean p0) {
        mRequestInitialAccessibilityFocus = p0;
    }
    public void setScreenReaderFocusable(boolean p0) {
        mScreenReaderFocusable = p0;
    }
    public void setScrollable(boolean p0) {
        mScrollable = p0;
    }
    public void setSelected(boolean p0) {
        mSelected = p0;
    }
    public void setShowingHintText(boolean p0) {
        mShowingHintText = p0;
    }
    public void setSource(android.view.View p0) {
        mSource = Ref.of(p0, AccessibilityNodeProvider.HOST_VIEW_ID);
    }
    public void setSource(android.view.View p0, int p1) {
        mSource = Ref.of(p0, p1);
    }
    public void setStateDescription(CharSequence p0) {
        mStateDescription = p0;
    }
    public void setSupplementalDescription(CharSequence p0) {
        mSupplementalDescription = p0;
    }
    public void setText(CharSequence p0) {
        mText = p0;
    }
    public void setTextEntryKey(boolean p0) {
        mTextEntryKey = p0;
    }
    public void setTextSelectable(boolean p0) {
        mTextSelectable = p0;
    }
    public void setTextSelection(int p0, int p1) {
        mTextSelectionStart = p0;
        mTextSelectionEnd = p1;
    }
    public void setTooltipText(CharSequence p0) {
        mTooltipText = p0;
    }
    public void setTouchDelegateInfo(android.view.accessibility.AccessibilityNodeInfo.TouchDelegateInfo p0) {
        mTouchDelegateInfo = p0;
    }
    public void setTraversalAfter(android.view.View p0) {
        mTraversalAfter = p0;
    }
    public void setTraversalAfter(android.view.View p0, int p1) {
        mTraversalAfter = p0;
    }
    public void setTraversalBefore(android.view.View p0) {
        mTraversalBefore = p0;
    }
    public void setTraversalBefore(android.view.View p0, int p1) {
        mTraversalBefore = p0;
    }
    public void setUniqueId(String p0) {
        mUniqueId = p0;
    }
    public void setViewIdResourceName(String p0) {
        mViewIdResourceName = p0;
    }
    public void setVisibleToUser(boolean p0) {
        mVisibleToUser = p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        // ponytail: nodes never leave the process; only the text and class name travel.
        android.text.TextUtils.writeToParcel(getText(), p0, p1);
        android.text.TextUtils.writeToParcel(getClassName(), p0, p1);
    }
    /** Copies the plain property fields of {@code p0}. */
    private void copyFields(AccessibilityNodeInfo p0) {
        mAccessibilityDataSensitive = p0.mAccessibilityDataSensitive;
        mAccessibilityFocused = p0.mAccessibilityFocused;
        mAvailableExtraData = p0.mAvailableExtraData;
        mCanOpenPopup = p0.mCanOpenPopup;
        mCheckable = p0.mCheckable;
        mChecked = p0.mChecked;
        mClassName = p0.mClassName;
        mClickable = p0.mClickable;
        mCollectionInfo = p0.mCollectionInfo;
        mCollectionItemInfo = p0.mCollectionItemInfo;
        mContainerTitle = p0.mContainerTitle;
        mContentDescription = p0.mContentDescription;
        mContentInvalid = p0.mContentInvalid;
        mContextClickable = p0.mContextClickable;
        mDismissable = p0.mDismissable;
        mDrawingOrder = p0.mDrawingOrder;
        mEditable = p0.mEditable;
        mEnabled = p0.mEnabled;
        mError = p0.mError;
        mExpandedState = p0.mExpandedState;
        mFieldRequired = p0.mFieldRequired;
        mFocusable = p0.mFocusable;
        mFocused = p0.mFocused;
        mGranularScrollingSupported = p0.mGranularScrollingSupported;
        mHeading = p0.mHeading;
        mHintText = p0.mHintText;
        mImportantForAccessibility = p0.mImportantForAccessibility;
        mInputType = p0.mInputType;
        mLiveRegion = p0.mLiveRegion;
        mLongClickable = p0.mLongClickable;
        mMaxTextLength = p0.mMaxTextLength;
        mMinDurationBetweenContentChanges = p0.mMinDurationBetweenContentChanges;
        mMovementGranularities = p0.mMovementGranularities;
        mMultiLine = p0.mMultiLine;
        mPackageName = p0.mPackageName;
        mPaneTitle = p0.mPaneTitle;
        mPassword = p0.mPassword;
        mRangeInfo = p0.mRangeInfo;
        mRequestInitialAccessibilityFocus = p0.mRequestInitialAccessibilityFocus;
        mScreenReaderFocusable = p0.mScreenReaderFocusable;
        mScrollable = p0.mScrollable;
        mSelected = p0.mSelected;
        mShowingHintText = p0.mShowingHintText;
        mStateDescription = p0.mStateDescription;
        mSupplementalDescription = p0.mSupplementalDescription;
        mText = p0.mText;
        mTextEntryKey = p0.mTextEntryKey;
        mTextSelectable = p0.mTextSelectable;
        mTooltipText = p0.mTooltipText;
        mTouchDelegateInfo = p0.mTouchDelegateInfo;
        mUniqueId = p0.mUniqueId;
        mViewIdResourceName = p0.mViewIdResourceName;
        mVisibleToUser = p0.mVisibleToUser;
    }

    /** An action a node supports: a standard id, or a custom one with a label. */
    public static final class AccessibilityAction implements android.os.Parcelable {
        public static final AccessibilityAction ACTION_ACCESSIBILITY_FOCUS = new AccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        public static final AccessibilityAction ACTION_CLEAR_ACCESSIBILITY_FOCUS = new AccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null);
        public static final AccessibilityAction ACTION_CLEAR_FOCUS = new AccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS, null);
        public static final AccessibilityAction ACTION_CLEAR_SELECTION = new AccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_SELECTION, null);
        public static final AccessibilityAction ACTION_CLICK = new AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null);
        public static final AccessibilityAction ACTION_COLLAPSE = new AccessibilityAction(AccessibilityNodeInfo.ACTION_COLLAPSE, null);
        public static final AccessibilityAction ACTION_CONTEXT_CLICK = new AccessibilityAction(android.R.id.accessibilityActionContextClick, null);
        public static final AccessibilityAction ACTION_COPY = new AccessibilityAction(AccessibilityNodeInfo.ACTION_COPY, null);
        public static final AccessibilityAction ACTION_CUT = new AccessibilityAction(AccessibilityNodeInfo.ACTION_CUT, null);
        public static final AccessibilityAction ACTION_DISMISS = new AccessibilityAction(AccessibilityNodeInfo.ACTION_DISMISS, null);
        public static final AccessibilityAction ACTION_DRAG_CANCEL = new AccessibilityAction(android.R.id.accessibilityActionDragCancel, null);
        public static final AccessibilityAction ACTION_DRAG_DROP = new AccessibilityAction(android.R.id.accessibilityActionDragDrop, null);
        public static final AccessibilityAction ACTION_DRAG_START = new AccessibilityAction(android.R.id.accessibilityActionDragStart, null);
        public static final AccessibilityAction ACTION_EXPAND = new AccessibilityAction(AccessibilityNodeInfo.ACTION_EXPAND, null);
        public static final AccessibilityAction ACTION_FOCUS = new AccessibilityAction(AccessibilityNodeInfo.ACTION_FOCUS, null);
        public static final AccessibilityAction ACTION_HIDE_TOOLTIP = new AccessibilityAction(android.R.id.accessibilityActionHideTooltip, null);
        public static final AccessibilityAction ACTION_IME_ENTER = new AccessibilityAction(android.R.id.accessibilityActionImeEnter, null);
        public static final AccessibilityAction ACTION_LONG_CLICK = new AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, null);
        public static final AccessibilityAction ACTION_MOVE_WINDOW = new AccessibilityAction(android.R.id.accessibilityActionMoveWindow, null);
        public static final AccessibilityAction ACTION_NEXT_AT_MOVEMENT_GRANULARITY = new AccessibilityAction(AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY, null);
        public static final AccessibilityAction ACTION_NEXT_HTML_ELEMENT = new AccessibilityAction(AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT, null);
        public static final AccessibilityAction ACTION_PAGE_DOWN = new AccessibilityAction(android.R.id.accessibilityActionPageDown, null);
        public static final AccessibilityAction ACTION_PAGE_LEFT = new AccessibilityAction(android.R.id.accessibilityActionPageLeft, null);
        public static final AccessibilityAction ACTION_PAGE_RIGHT = new AccessibilityAction(android.R.id.accessibilityActionPageRight, null);
        public static final AccessibilityAction ACTION_PAGE_UP = new AccessibilityAction(android.R.id.accessibilityActionPageUp, null);
        public static final AccessibilityAction ACTION_PASTE = new AccessibilityAction(AccessibilityNodeInfo.ACTION_PASTE, null);
        public static final AccessibilityAction ACTION_PRESS_AND_HOLD = new AccessibilityAction(android.R.id.accessibilityActionPressAndHold, null);
        public static final AccessibilityAction ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY = new AccessibilityAction(AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY, null);
        public static final AccessibilityAction ACTION_PREVIOUS_HTML_ELEMENT = new AccessibilityAction(AccessibilityNodeInfo.ACTION_PREVIOUS_HTML_ELEMENT, null);
        public static final AccessibilityAction ACTION_SCROLL_BACKWARD = new AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null);
        public static final AccessibilityAction ACTION_SCROLL_DOWN = new AccessibilityAction(android.R.id.accessibilityActionScrollDown, null);
        public static final AccessibilityAction ACTION_SCROLL_FORWARD = new AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null);
        public static final AccessibilityAction ACTION_SCROLL_IN_DIRECTION = new AccessibilityAction(android.R.id.accessibilityActionScrollInDirection, null);
        public static final AccessibilityAction ACTION_SCROLL_LEFT = new AccessibilityAction(android.R.id.accessibilityActionScrollLeft, null);
        public static final AccessibilityAction ACTION_SCROLL_RIGHT = new AccessibilityAction(android.R.id.accessibilityActionScrollRight, null);
        public static final AccessibilityAction ACTION_SCROLL_TO_POSITION = new AccessibilityAction(android.R.id.accessibilityActionScrollToPosition, null);
        public static final AccessibilityAction ACTION_SCROLL_UP = new AccessibilityAction(android.R.id.accessibilityActionScrollUp, null);
        public static final AccessibilityAction ACTION_SELECT = new AccessibilityAction(AccessibilityNodeInfo.ACTION_SELECT, null);
        public static final AccessibilityAction ACTION_SET_PROGRESS = new AccessibilityAction(android.R.id.accessibilityActionSetProgress, null);
        public static final AccessibilityAction ACTION_SET_SELECTION = new AccessibilityAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, null);
        public static final AccessibilityAction ACTION_SET_TEXT = new AccessibilityAction(AccessibilityNodeInfo.ACTION_SET_TEXT, null);
        public static final AccessibilityAction ACTION_SHOW_ON_SCREEN = new AccessibilityAction(android.R.id.accessibilityActionShowOnScreen, null);
        public static final AccessibilityAction ACTION_SHOW_TEXT_SUGGESTIONS = new AccessibilityAction(android.R.id.accessibilityActionShowTextSuggestions, null);
        public static final AccessibilityAction ACTION_SHOW_TOOLTIP = new AccessibilityAction(android.R.id.accessibilityActionShowTooltip, null);
        public static final android.os.Parcelable.Creator<android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction> CREATOR =
                new android.os.Parcelable.Creator<AccessibilityAction>() {
                    @Override
                    public AccessibilityAction createFromParcel(android.os.Parcel in) {
                        int id = in.readInt();
                        return new AccessibilityAction(id,
                                android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in));
                    }

                    @Override
                    public AccessibilityAction[] newArray(int size) {
                        return new AccessibilityAction[size];
                    }
                };
        private final int mActionId;
        private final CharSequence mLabel;

        public AccessibilityAction(int p0, CharSequence p1) {
            mActionId = p0;
            mLabel = p1;
        }

        static boolean isStandardId(int id) {
            return Integer.bitCount(id) == 1 && (id & ACTION_TYPE_MASK) == 0;
        }

        /** The standard action of a legacy bit, as AOSP's getActionSingleton. */
        static AccessibilityAction forStandardId(int id) {
            return new AccessibilityAction(id, null);
        }

        public int describeContents() {
            return 0;
        }
        public int getId() {
            return mActionId;
        }
        public CharSequence getLabel() {
            return mLabel;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            p0.writeInt(mActionId);
            android.text.TextUtils.writeToParcel(mLabel, p0, p1);
        }

        /** AOSP: actions are equal by id. */
        @Override
        public boolean equals(Object other) {
            return other instanceof AccessibilityAction a && a.mActionId == mActionId;
        }

        @Override
        public int hashCode() {
            return mActionId;
        }

        @Override
        public String toString() {
            return "AccessibilityAction: " + mActionId + " - " + mLabel;
        }
    }

    /** Rows and columns of a collection node. */
    public static final class CollectionInfo {
        public static final int SELECTION_MODE_MULTIPLE = 2;
        public static final int SELECTION_MODE_NONE = 0;
        public static final int SELECTION_MODE_SINGLE = 1;
        public static final int UNDEFINED = -1;
        private int mRowCount;
        private int mColumnCount;
        private boolean mHierarchical;
        private int mSelectionMode;
        private int mItemCount = UNDEFINED;
        private int mImportantForAccessibilityItemCount = UNDEFINED;

        public CollectionInfo(int p0, int p1, boolean p2) {
            this(p0, p1, p2, SELECTION_MODE_NONE);
        }
        public CollectionInfo(int p0, int p1, boolean p2, int p3) {
            mRowCount = p0;
            mColumnCount = p1;
            mHierarchical = p2;
            mSelectionMode = p3;
        }
        public int getColumnCount() {
            return mColumnCount;
        }
        public int getImportantForAccessibilityItemCount() {
            return mImportantForAccessibilityItemCount;
        }
        public int getItemCount() {
            return mItemCount;
        }
        public int getRowCount() {
            return mRowCount;
        }
        public int getSelectionMode() {
            return mSelectionMode;
        }
        public boolean isHierarchical() {
            return mHierarchical;
        }
        @Deprecated public static android.view.accessibility.AccessibilityNodeInfo.CollectionInfo obtain(int p0, int p1, boolean p2) {
            return new CollectionInfo(p0, p1, p2);
        }
        @Deprecated public static android.view.accessibility.AccessibilityNodeInfo.CollectionInfo obtain(int p0, int p1, boolean p2, int p3) {
            return new CollectionInfo(p0, p1, p2, p3);
        }

        /** Builds a CollectionInfo. */
        public static final class Builder {
            private final CollectionInfo mInfo = new CollectionInfo(0, 0, false);

            public Builder() {
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo build() {
                CollectionInfo c = new CollectionInfo(mInfo.mRowCount, mInfo.mColumnCount,
                        mInfo.mHierarchical, mInfo.mSelectionMode);
                c.mItemCount = mInfo.mItemCount;
                c.mImportantForAccessibilityItemCount = mInfo.mImportantForAccessibilityItemCount;
                return c;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setColumnCount(int p0) {
                mInfo.mColumnCount = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setHierarchical(boolean p0) {
                mInfo.mHierarchical = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setImportantForAccessibilityItemCount(int p0) {
                mInfo.mImportantForAccessibilityItemCount = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setItemCount(int p0) {
                mInfo.mItemCount = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setRowCount(int p0) {
                mInfo.mRowCount = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setSelectionMode(int p0) {
                mInfo.mSelectionMode = p0;
                return this;
            }
        }
    }

    /** The position of an item node in its collection. */
    public static final class CollectionItemInfo {
        private int mRowIndex;
        private int mRowSpan;
        private int mColumnIndex;
        private int mColumnSpan;
        private boolean mHeading;
        private boolean mSelected;
        private String mRowTitle;
        private String mColumnTitle;

        public CollectionItemInfo(int p0, int p1, int p2, int p3, boolean p4) {
            this(p0, p1, p2, p3, p4, false);
        }
        public CollectionItemInfo(int p0, int p1, int p2, int p3, boolean p4, boolean p5) {
            mRowIndex = p0;
            mRowSpan = p1;
            mColumnIndex = p2;
            mColumnSpan = p3;
            mHeading = p4;
            mSelected = p5;
        }
        public int getColumnIndex() {
            return mColumnIndex;
        }
        public int getColumnSpan() {
            return mColumnSpan;
        }
        public String getColumnTitle() {
            return mColumnTitle;
        }
        public int getRowIndex() {
            return mRowIndex;
        }
        public int getRowSpan() {
            return mRowSpan;
        }
        public String getRowTitle() {
            return mRowTitle;
        }
        @Deprecated public boolean isHeading() {
            return mHeading;
        }
        public boolean isSelected() {
            return mSelected;
        }
        @Deprecated public static android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo obtain(int p0, int p1, int p2, int p3, boolean p4) {
            return new CollectionItemInfo(p0, p1, p2, p3, p4);
        }
        @Deprecated public static android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo obtain(int p0, int p1, int p2, int p3, boolean p4, boolean p5) {
            return new CollectionItemInfo(p0, p1, p2, p3, p4, p5);
        }

        /** Builds a CollectionItemInfo. */
        public static final class Builder {
            private final CollectionItemInfo mInfo = new CollectionItemInfo(0, 0, 0, 0, false);

            public Builder() {
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo build() {
                CollectionItemInfo c = new CollectionItemInfo(mInfo.mRowIndex, mInfo.mRowSpan,
                        mInfo.mColumnIndex, mInfo.mColumnSpan, mInfo.mHeading, mInfo.mSelected);
                c.mRowTitle = mInfo.mRowTitle;
                c.mColumnTitle = mInfo.mColumnTitle;
                return c;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setColumnIndex(int p0) {
                mInfo.mColumnIndex = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setColumnSpan(int p0) {
                mInfo.mColumnSpan = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setColumnTitle(String p0) {
                mInfo.mColumnTitle = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setHeading(boolean p0) {
                mInfo.mHeading = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setRowIndex(int p0) {
                mInfo.mRowIndex = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setRowSpan(int p0) {
                mInfo.mRowSpan = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setRowTitle(String p0) {
                mInfo.mRowTitle = p0;
                return this;
            }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setSelected(boolean p0) {
                mInfo.mSelected = p0;
                return this;
            }
        }
    }

    /** Text rendering facts a service may ask for; never produced here. */
    public static final class ExtraRenderingInfo {
        ExtraRenderingInfo() {
        }
        public android.util.Size getLayoutSize() {
            return null;
        }
        public float getTextSizeInPx() {
            return -1f;
        }
        public int getTextSizeUnit() {
            return -1;
        }
    }

    /** The range of a progress or seek node. */
    public static final class RangeInfo {
        public static final android.view.accessibility.AccessibilityNodeInfo.RangeInfo INDETERMINATE =
                new RangeInfo(3, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY,
                        Float.NEGATIVE_INFINITY);
        public static final int RANGE_TYPE_FLOAT = 1;
        public static final int RANGE_TYPE_INDETERMINATE = 3;
        public static final int RANGE_TYPE_INT = 0;
        public static final int RANGE_TYPE_PERCENT = 2;
        private final int mType;
        private final float mMin;
        private final float mMax;
        private final float mCurrent;

        public RangeInfo(int p0, float p1, float p2, float p3) {
            mType = p0;
            mMin = p1;
            mMax = p2;
            mCurrent = p3;
        }
        public float getCurrent() {
            return mCurrent;
        }
        public float getMax() {
            return mMax;
        }
        public float getMin() {
            return mMin;
        }
        public int getType() {
            return mType;
        }
        @Deprecated public static android.view.accessibility.AccessibilityNodeInfo.RangeInfo obtain(int p0, float p1, float p2, float p3) {
            return new RangeInfo(p0, p1, p2, p3);
        }
    }

    /** Regions of a TouchDelegate and the views they delegate to. */
    public static final class TouchDelegateInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.view.accessibility.AccessibilityNodeInfo.TouchDelegateInfo> CREATOR =
                new android.os.Parcelable.Creator<TouchDelegateInfo>() {
                    @Override
                    public TouchDelegateInfo createFromParcel(android.os.Parcel in) {
                        throw new droiduin.NotImplemented(
                                "android.view.accessibility.AccessibilityNodeInfo.TouchDelegateInfo#CREATOR");
                    }

                    @Override
                    public TouchDelegateInfo[] newArray(int size) {
                        return new TouchDelegateInfo[size];
                    }
                };
        private final java.util.ArrayList<android.graphics.Region> mRegions;
        private final java.util.ArrayList<android.view.View> mTargets;

        public TouchDelegateInfo(java.util.Map<android.graphics.Region, android.view.View> p0) {
            if (p0.isEmpty()) {
                throw new IllegalArgumentException("targetMap should not be empty.");
            }
            mRegions = new java.util.ArrayList<>(p0.keySet());
            mTargets = new java.util.ArrayList<>(p0.values());
        }
        public int describeContents() {
            return 0;
        }
        public android.graphics.Region getRegionAt(int p0) {
            return mRegions.get(p0);
        }
        public int getRegionCount() {
            return mRegions.size();
        }
        public android.view.accessibility.AccessibilityNodeInfo getTargetForRegion(android.graphics.Region p0) {
            int i = mRegions.indexOf(p0);
            return i < 0 ? null : nodeFor(mTargets.get(i), AccessibilityNodeProvider.HOST_VIEW_ID);
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented(
                    "android.view.accessibility.AccessibilityNodeInfo.TouchDelegateInfo#writeToParcel");
        }
    }
}
