package com.example.views;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Icon;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.RemoteViewsService;
import android.widget.ProgressBar;
import android.widget.RemoteViews;
import android.widget.TextView;

/**
 * RemoteViews applied in-process: text, color, reflection setters, visibility, images
 * (bitmap, resource, icon), a progress bar, padding and layout width, a nested RemoteViews,
 * a click PendingIntent (delivered to a registered receiver), reapply, clone, and a failing
 * reflection action. One log line, plus the receiver's. Then collections: fixed items with an
 * empty view, an item click filling in the list's pending intent template, and items from a
 * RemoteViewsService bound in-process; one line, plus two asynchronous "remote async" ones.
 */
final class RemoteViewsCheck {
    private static final String CLICK = "com.example.views.REMOTE_CLICK";

    private RemoteViewsCheck() {
    }

    static void run(MainActivity a) {
        String pkg = a.getPackageName();
        a.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                Log.d(MainActivity.TAG, "remote click bounds=" + (intent.getSourceBounds() != null));
                context.unregisterReceiver(this);
            }
        }, new IntentFilter(CLICK), Context.RECEIVER_NOT_EXPORTED);
        PendingIntent click = PendingIntent.getBroadcast(a, 0,
                new Intent(CLICK).setPackage(pkg), PendingIntent.FLAG_MUTABLE);

        Bitmap red = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        red.eraseColor(0xffff0000);
        Bitmap blue = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        blue.eraseColor(0xff0000ff);

        RemoteViews rv = new RemoteViews(pkg, R.layout.remote);
        rv.setTextViewText(R.id.remote_title, "Hello");
        rv.setTextColor(R.id.remote_title, 0xff00ff00);
        rv.setInt(R.id.remote_title, "setMaxLines", 2);
        rv.setBoolean(R.id.remote_title, "setEnabled", false);
        rv.setFloat(R.id.remote_title, "setAlpha", 0.5f);
        rv.setOnClickPendingIntent(R.id.remote_title, click);
        rv.setCharSequence(R.id.remote_hidden, "setText", R.string.tap);
        rv.setViewVisibility(R.id.remote_hidden, View.GONE);
        rv.setImageViewBitmap(R.id.remote_image, red);
        rv.setViewLayoutWidth(R.id.remote_image, 30, TypedValue.COMPLEX_UNIT_DIP);
        rv.setImageViewResource(R.id.remote_res, R.drawable.square);
        rv.setImageViewIcon(R.id.remote_icon, Icon.createWithBitmap(blue));
        rv.setProgressBar(R.id.remote_progress, 10, 4, false);
        rv.setViewPadding(R.id.remote_root, 1, 2, 3, 4);
        RemoteViews item = new RemoteViews(pkg, R.layout.remote_item);
        item.setTextViewText(R.id.remote_item, "nested");
        rv.addView(R.id.remote_box, item);

        FrameLayout parent = new FrameLayout(a);
        View root = rv.apply(a, parent);
        TextView title = (TextView) root.findViewById(R.id.remote_title);
        TextView hidden = (TextView) root.findViewById(R.id.remote_hidden);
        ImageView image = (ImageView) root.findViewById(R.id.remote_image);
        ProgressBar progress = (ProgressBar) root.findViewById(R.id.remote_progress);
        ViewGroup box = (ViewGroup) root.findViewById(R.id.remote_box);
        StringBuilder sb = new StringBuilder("remote");
        sb.append(" parent=").append(root.getParent())
                .append(" title=").append(title.getText())
                .append(",").append(Integer.toHexString(title.getCurrentTextColor()))
                .append(",").append(title.getMaxLines())
                .append(",").append(title.isEnabled())
                .append(",").append(title.getAlpha())
                .append(" hidden=").append(hidden.getText()).append(",").append(hidden.getVisibility())
                .append(" image=").append(image.getDrawable() instanceof BitmapDrawable)
                .append(",").append(image.getLayoutParams().width)
                .append(" res=").append(((ImageView) root.findViewById(R.id.remote_res)).getDrawable() != null)
                .append(" icon=").append(((ImageView) root.findViewById(R.id.remote_icon)).getDrawable() != null)
                .append(" progress=").append(progress.getMax()).append(",").append(progress.getProgress())
                .append(" padding=").append(root.getPaddingLeft()).append(root.getPaddingTop())
                .append(root.getPaddingRight()).append(root.getPaddingBottom())
                .append(" box=").append(box.getChildCount()).append(",")
                .append(((TextView) box.getChildAt(0)).getText());
        Bitmap png = a.render(root, 100, 60);
        sb.append(" probe=").append(Integer.toHexString(png.getPixel(50, 10)));

        RemoteViews update = new RemoteViews(pkg, R.layout.remote);
        update.setTextViewText(R.id.remote_title, "Again");
        update.reapply(a, root);
        sb.append(" reapplied=").append(title.getText())
                .append(" clone=").append(rv.clone().getLayoutId() == R.layout.remote);

        RemoteViews bad = new RemoteViews(pkg, R.layout.remote);
        bad.setInt(R.id.remote_title, "noSuchMethod", 1);
        try {
            bad.apply(a, new LinearLayout(a));
            sb.append(" bad=applied");
        } catch (RemoteViews.ActionException e) {
            sb.append(" bad=ActionException");
        }
        sb.append(" click=").append(title.performClick());
        Log.d(MainActivity.TAG, sb.toString());
        collections(a);
    }

    private static final String FILL_IN = "com.example.views.REMOTE_FILL_IN";
    /** The list the service's items fill, logged once they arrive. */
    private static ListView sServiceList;

    private static RemoteViews item(String pkg, String text) {
        RemoteViews item = new RemoteViews(pkg, R.layout.remote_item);
        item.setTextViewText(R.id.remote_item, text);
        item.setOnClickFillInIntent(R.id.remote_item, new Intent().putExtra("n", text));
        return item;
    }

    private static String first(ListView list) {
        ListAdapter adapter = list.getAdapter();
        ViewGroup frame = (ViewGroup) adapter.getView(0, null, list);
        return String.valueOf(((TextView) frame.getChildAt(0)).getText());
    }

    private static void collections(MainActivity a) {
        String pkg = a.getPackageName();
        a.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                Log.d(MainActivity.TAG, "remote async fillIn n=" + intent.getStringExtra("n")
                        + " bounds=" + (intent.getSourceBounds() != null));
                context.unregisterReceiver(this);
            }
        }, new IntentFilter(FILL_IN), Context.RECEIVER_NOT_EXPORTED);
        PendingIntent template = PendingIntent.getBroadcast(a, 1,
                new Intent(FILL_IN).setPackage(pkg), PendingIntent.FLAG_MUTABLE);

        RemoteViews.RemoteCollectionItems items = new RemoteViews.RemoteCollectionItems.Builder()
                .addItem(1, item(pkg, "one")).addItem(2, item(pkg, "two"))
                .setHasStableIds(true).build();
        RemoteViews rv = new RemoteViews(pkg, R.layout.remote_list);
        rv.setRemoteAdapter(R.id.remote_list, items);
        rv.setEmptyView(R.id.remote_list, R.id.remote_empty);
        rv.setPendingIntentTemplate(R.id.remote_list, template);
        rv.setScrollPosition(R.id.remote_list, 1);
        View root = rv.apply(a, new FrameLayout(a));
        ListView list = (ListView) root.findViewById(R.id.remote_list);
        ListAdapter adapter = list.getAdapter();
        StringBuilder sb = new StringBuilder("remote collection");
        sb.append(" count=").append(adapter.getCount())
                .append(" ids=").append(adapter.getItemId(0)).append(",").append(adapter.getItemId(1))
                .append(" stable=").append(adapter.hasStableIds())
                .append(" types=").append(items.getViewTypeCount())
                .append(" first=").append(first(list))
                .append(" empty=").append(list.getEmptyView() == root.findViewById(R.id.remote_empty))
                .append(" itemClick=").append(list.performItemClick(adapter.getView(1, null, list), 1, 2));
        try {
            new RemoteViews.RemoteCollectionItems.Builder().addItem(1, item(pkg, "a"))
                    .addItem(2, new RemoteViews(pkg, R.layout.remote)).setViewTypeCount(1).build();
            sb.append(" types=accepted");
        } catch (IllegalArgumentException e) {
            sb.append(" types=IllegalArgument");
        }
        Log.d(MainActivity.TAG, sb.toString());

        RemoteViews fromService = new RemoteViews(pkg, R.layout.remote_list);
        fromService.setRemoteAdapter(R.id.remote_list,
                new Intent(a, Items.class).putExtra("prefix", "s"));
        sServiceList = (ListView) fromService.apply(a, new FrameLayout(a))
                .findViewById(R.id.remote_list);
    }

    /** Items from a factory: logs the list once they arrive. */
    public static class Items extends RemoteViewsService {
        @Override
        public RemoteViewsFactory onGetViewFactory(Intent intent) {
            String prefix = intent.getStringExtra("prefix");
            return new RemoteViewsFactory() {
                private int mCount;

                @Override
                public void onCreate() {
                    mCount = 3;
                }

                @Override
                public void onDataSetChanged() {
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                            Log.d(MainActivity.TAG, "remote async service count="
                                    + sServiceList.getAdapter().getCount() + " first="
                                    + first(sServiceList) + " id="
                                    + sServiceList.getAdapter().getItemId(2)));
                }

                @Override
                public void onDestroy() {
                }

                @Override
                public int getCount() {
                    return mCount;
                }

                @Override
                public RemoteViews getViewAt(int position) {
                    return item(getPackageName(), prefix + position);
                }

                @Override
                public RemoteViews getLoadingView() {
                    return null;
                }

                @Override
                public int getViewTypeCount() {
                    return 1;
                }

                @Override
                public long getItemId(int position) {
                    return 10 + position;
                }

                @Override
                public boolean hasStableIds() {
                    return true;
                }
            };
        }
    }
}
