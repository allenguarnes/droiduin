package com.example.activities;

import android.app.Dialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

/**
 * Live phase only, on a translucent theme (Theme.Translucent.NoTitleBar with a light
 * colorBackground): a 100 px square of its color at the top left, the Activity below showing
 * around it. Clicks on the square make it opaque (setTranslucent(false)), then translucent
 * again. Started first ("root"), with nothing of the app beneath, a click instead shows a
 * bottom sheet: a 100 px tall dialog at the bottom that dims what is behind it by half.
 */
public class TranslucentActivity extends LoggingActivity {
    private boolean mOpaque;

    @Override
    int color() {
        return 0xff30c060;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final boolean root = "root".equals(getIntent().getStringExtra("q"));
        View square = new View(this);
        square.setBackgroundColor(color());
        square.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (root) {
                    showSheet();
                    return;
                }
                mOpaque = !mOpaque;
                log("setTranslucent " + !mOpaque + " " + setTranslucent(!mOpaque));
            }
        });
        setContentView(square, new ViewGroup.LayoutParams(100, 100));
    }

    private void showSheet() {
        Dialog sheet = new Dialog(this);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View content = new View(this);
        content.setBackgroundColor(0xff3060c0);
        sheet.setContentView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 100));
        Window w = sheet.getWindow();
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xff3060c0));
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setGravity(Gravity.BOTTOM);
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(0.5f);
        sheet.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                log("sheet shown");
            }
        });
        sheet.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                log("sheet dismissed");
            }
        });
        sheet.show();
    }
}
