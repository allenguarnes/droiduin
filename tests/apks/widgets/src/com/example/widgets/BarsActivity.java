package com.example.widgets;

import android.app.Activity;
import android.os.Bundle;
import android.view.Menu;
import android.widget.Toolbar;

/**
 * The window's ActionBar (title, subtitle, action items, overflow) over a framework Toolbar
 * with a navigation icon, title, subtitle and the same menu; WithToolbar has the Toolbar only.
 */
public class BarsActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.bars);
        if (getActionBar() != null) {
            getActionBar().setSubtitle("Subtitle");
        }
        Toolbar t = (Toolbar) findViewById(R.id.toolbar);
        t.setTitle("Toolbar title");
        t.setSubtitle("Toolbar subtitle");
        t.setNavigationIcon(android.R.drawable.ic_menu_revert);
        t.inflateMenu(R.menu.bars);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.bars, menu);
        return true;
    }

    /** No window ActionBar: the Toolbar is the only bar. */
    public static class WithToolbar extends BarsActivity {}
}
