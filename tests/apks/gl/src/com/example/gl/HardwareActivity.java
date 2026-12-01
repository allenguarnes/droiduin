package com.example.gl;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;

/**
 * A HARDWARE bitmap (Glide's and Coil's choice when allowed), 1000x1000 px, left half pink
 * (#e91e63), right half indigo (#3f51b5), decoded with inPreferredConfig HARDWARE and shown
 * stretched over the whole window. Three seconds after the first draw (the GPU renderer has
 * taken over and uploaded it), its config and a software copy's pixels (read back from the
 * GPU) are logged: {@code hardware HARDWARE copy #e91e63 #3f51b5}.
 */
public class HardwareActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Bitmap src = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888);
        src.eraseColor(0xff3f51b5);
        for (int y = 0; y < 1000; y++) {
            for (int x = 0; x < 500; x++) {
                src.setPixel(x, y, 0xffe91e63);
            }
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        src.compress(Bitmap.CompressFormat.PNG, 100, png);
        src.recycle();
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.HARDWARE;
        final Bitmap hw = BitmapFactory.decodeByteArray(png.toByteArray(), 0, png.size(), o);
        ImageView view = new ImageView(this);
        view.setScaleType(ImageView.ScaleType.FIT_XY);
        view.setImageBitmap(hw);
        setContentView(view);
        view.postDelayed(() -> {
            Bitmap copy = hw.copy(Bitmap.Config.ARGB_8888, false);
            Log.d(MainActivity.TAG, "hardware " + hw.getConfig() + " copy "
                    + hex(copy.getPixel(100, 500)) + " " + hex(copy.getPixel(900, 500)));
        }, 3000);
    }

    static String hex(int c) {
        return String.format("#%06x", c & 0xffffff);
    }
}
