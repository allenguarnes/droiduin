package android.widget;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.view.View;
import android.view.ViewGroup;

/**
 * Adapters of remote collections, applied in the app's own process: one over the
 * {@link RemoteViewsService} an intent names ({@link AbsListView#setRemoteViewsAdapter}), one
 * over fixed {@link RemoteViews.RemoteCollectionItems}. Each item is its RemoteViews applied
 * inside a frame, as AOSP's RemoteViewsFrameLayout holds it (so a template's item click finds
 * the fill-in intent on the frame's child).
 */
final class RemoteViewsAdapter extends BaseAdapter implements ServiceConnection {
    private final Context mContext;
    private final AbsListView mHost;
    private RemoteViewsService.RemoteViewsFactory mFactory;

    RemoteViewsAdapter(Context context, Intent intent, AbsListView host) {
        mContext = context;
        mHost = host;
        if (!context.bindService(intent, this, Context.BIND_AUTO_CREATE)) {
            android.util.Log.e("RemoteViewsAdapter", "Cannot bind " + intent);
        }
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
        mFactory = RemoteViewsService.factoryOf(service);
        if (mFactory == null) {
            return;
        }
        mFactory.onDataSetChanged();
        mHost.onRemoteAdapterConnected();
        notifyDataSetChanged();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        // As AOSP: the items shown so far stay.
        mHost.onRemoteAdapterDisconnected();
    }

    @Override
    public int getCount() {
        return mFactory != null ? mFactory.getCount() : 0;
    }

    @Override
    public Object getItem(int position) {
        return null;
    }

    @Override
    public long getItemId(int position) {
        return mFactory != null ? mFactory.getItemId(position) : position;
    }

    @Override
    public boolean hasStableIds() {
        return mFactory != null && mFactory.hasStableIds();
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        RemoteViews rv = mFactory.getViewAt(position);
        if (rv == null) {
            rv = mFactory.getLoadingView();
        }
        return itemView(mContext, rv, convertView, parent);
    }

    /**
     * {@code rv} applied in a frame: reapplied to {@code convertView}'s content when that came
     * from the same layout, else inflated anew.
     */
    static View itemView(Context context, RemoteViews rv, View convertView, ViewGroup parent) {
        FrameLayout frame = convertView instanceof FrameLayout f ? f : new FrameLayout(context);
        if (rv == null) {
            frame.removeAllViews();
            return frame;
        }
        View content = frame.getChildCount() == 1 ? frame.getChildAt(0) : null;
        if (content != null && Integer.valueOf(rv.getLayoutId()).equals(frame.getTag())) {
            rv.reapply(context, content);
        } else {
            frame.removeAllViews();
            frame.addView(rv.apply(context, frame));
            frame.setTag(rv.getLayoutId());
        }
        return frame;
    }

    /** The items of a {@link RemoteViews.RemoteCollectionItems}. */
    static final class Items extends BaseAdapter {
        private final Context mContext;
        private final RemoteViews.RemoteCollectionItems mItems;

        Items(Context context, RemoteViews.RemoteCollectionItems items) {
            mContext = context;
            mItems = items;
        }

        @Override
        public int getCount() {
            return mItems.getItemCount();
        }

        @Override
        public Object getItem(int position) {
            return null;
        }

        @Override
        public long getItemId(int position) {
            return mItems.getItemId(position);
        }

        @Override
        public boolean hasStableIds() {
            return mItems.hasStableIds();
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            return itemView(mContext, mItems.getItemView(position), convertView, parent);
        }
    }
}
