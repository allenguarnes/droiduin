package com.example.relayout;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.transition.Fade;
import android.transition.TransitionSet;
import android.util.Log;
import android.view.View;

/**
 * A window with enter transitions that it postpones for 200 ms after it is created, as a media
 * viewer waiting for its picture (WhatsApp's starts its video player when they end). Logs,
 * 600 ms later, what their listeners heard, and finishes. Started with a shared element
 * first, it starts itself with a scene transition without one, then plainly.
 */
public class SceneActivity extends Activity {
    /** Starts it as {@code how} says: "shared" (with {@code element}), "content", "plain". */
    static void start(Activity from, View element, String how) {
        ActivityOptions options = "shared".equals(how)
                ? ActivityOptions.makeSceneTransitionAnimation(from, element, "hero")
                : "content".equals(how) ? ActivityOptions.makeSceneTransitionAnimation(from)
                : ActivityOptions.makeBasic();
        from.startActivity(new Intent(from, SceneActivity.class).putExtra("start", how),
                options.toBundle());
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final View hero = new View(this);
        setContentView(hero);
        final StringBuilder order = new StringBuilder();
        TransitionSet shared = new TransitionSet().addTransition(new Fade());
        shared.addListener(new MainActivity.Heard("shared", order, hero, null));
        Fade content = new Fade();
        content.addListener(new MainActivity.Heard("content", order, hero, null));
        getWindow().setSharedElementEnterTransition(shared);
        getWindow().setEnterTransition(content);
        postponeEnterTransition();
        final Handler handler = new Handler();
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                order.append(" ready");
                startPostponedEnterTransition();
            }
        }, 200);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                String how = getIntent().getStringExtra("start");
                Log.d(MainActivity.TAG, "scene " + how
                        + ":" + order.toString().replaceAll("end=[1-9][0-9]*", "end"));
                if (!"plain".equals(how)) {
                    start(SceneActivity.this, null, "shared".equals(how) ? "content" : "plain");
                }
                finish();
            }
        }, 800);
    }
}
