package com.example.window;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.util.Pair;
import android.view.WindowMetrics;

import androidx.window.extensions.WindowExtensions;
import androidx.window.extensions.core.util.function.Consumer;
import androidx.window.extensions.core.util.function.Predicate;
import androidx.window.extensions.embedding.ActivityEmbeddingComponent;
import androidx.window.extensions.embedding.EmbeddingRule;
import androidx.window.extensions.embedding.SplitAttributes;
import androidx.window.extensions.embedding.SplitInfo;
import androidx.window.extensions.embedding.SplitPairRule;
import androidx.window.extensions.embedding.SplitRule;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The launcher activity (red): logs the extensions' vendor API level, pairs itself with
 * {@link DetailActivity} in a SplitPairRule (side by side, half and half, when the task window
 * is at least 600 dp wide, as androidx.window's default minWidthDp), logs the splits, and
 * starts the detail activity when pressed.
 */
public class MainActivity extends WindowActivity {
    private static boolean sRulesSet;

    @Override
    String name() {
        return "Main";
    }

    @Override
    int color() {
        return 0xffc03030;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        WindowExtensions ext = extensions();
        Log.d(TAG, ext != null ? "extensions level=" + ext.getVendorApiLevel() : "no extensions");
        ActivityEmbeddingComponent embedding = ext != null
                ? ext.getActivityEmbeddingComponent() : null;
        if (embedding != null && !sRulesSet) {
            sRulesSet = true;
            final float density = getResources().getDisplayMetrics().density;
            Predicate<Pair<Activity, Activity>> pair = p ->
                    p.first instanceof MainActivity && p.second instanceof DetailActivity;
            Predicate<Pair<Activity, Intent>> start = p -> p.first instanceof MainActivity
                    && p.second.getComponent() != null
                    && p.second.getComponent().getClassName()
                            .equals(DetailActivity.class.getName());
            Predicate<WindowMetrics> wide = m -> m.getBounds().width() >= 600 * density;
            SplitPairRule rule = new SplitPairRule.Builder(pair, start, wide)
                    .setDefaultSplitAttributes(new SplitAttributes.Builder()
                            .setSplitType(new SplitAttributes.SplitType.RatioSplitType(0.5f))
                            .setLayoutDirection(SplitAttributes.LayoutDirection.LEFT_TO_RIGHT)
                            .build())
                    .setFinishPrimaryWithSecondary(SplitRule.FINISH_NEVER)
                    .setFinishSecondaryWithPrimary(SplitRule.FINISH_ALWAYS)
                    .build();
            Set<EmbeddingRule> rules = new HashSet<>();
            rules.add(rule);
            embedding.setEmbeddingRules(rules);
            Consumer<List<SplitInfo>> splitsLogger = splits -> {
                StringBuilder sb = new StringBuilder("splits=").append(splits.size());
                for (SplitInfo s : splits) {
                    sb.append(" shown=").append(!(s.getSplitAttributes().getSplitType()
                            instanceof SplitAttributes.SplitType.ExpandContainersSplitType));
                }
                Log.d(TAG, sb.toString());
            };
            embedding.setSplitInfoCallback(splitsLogger);
        }
        super.onCreate(savedInstanceState);
    }

    @Override
    void onTouched() {
        startActivity(new Intent(this, DetailActivity.class));
    }
}
