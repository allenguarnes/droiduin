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
import android.widget.ProgressBar;
import android.widget.RemoteViews;
import android.widget.TextView;

/**
 * RemoteViews applied in-process: text, color, reflection setters, visibility, images
 * (bitmap, resource, icon), a progress bar, padding and layout width, a nested RemoteViews,
 * a click PendingIntent (delivered to a registered receiver), reapply, clone, and a failing
 * reflection action. One log line, plus the receiver's.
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
    }
}
