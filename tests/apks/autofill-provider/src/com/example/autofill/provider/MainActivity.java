package com.example.autofill.provider;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.autofill.AutofillManager;

/**
 * Asks to be the autofill service (as password managers do on first run), then exits once
 * back in the foreground. Like Bitwarden, it checks whether autofill is on whenever the app
 * comes to the foreground (its started activities going from none to one, as androidx's
 * ProcessLifecycleOwner reports), and logs its own lifecycle.
 */
public class MainActivity extends Activity {
    private static int sStarted;
    private static boolean sWatching;
    private boolean mAnswered;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (!sWatching) {
            sWatching = true;
            getApplication().registerActivityLifecycleCallbacks(new Foreground());
        }
        super.onCreate(savedInstanceState);
        AutofillManager afm = getSystemService(AutofillManager.class);
        Log.d(FixtureService.TAG, "supported " + afm.isAutofillSupported() + " enabled "
                + afm.hasEnabledAutofillServices());
        Intent intent = new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE)
                .setData(Uri.parse("package:" + getPackageName()));
        startActivityForResult(intent, 7);
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        Log.d(FixtureService.TAG, "restart");
    }

    @Override
    protected void onStart() {
        super.onStart();
        Log.d(FixtureService.TAG, "start");
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(FixtureService.TAG, "resume");
        if (mAnswered) {
            finish();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.d(FixtureService.TAG, "pause");
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d(FixtureService.TAG, "stop");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        AutofillManager afm = getSystemService(AutofillManager.class);
        Log.d(FixtureService.TAG, "set service result " + resultCode + " enabled "
                + afm.hasEnabledAutofillServices() + " component "
                + afm.getAutofillServiceComponentName());
        mAnswered = true;
    }

    /** Bitwarden's check (AutofillActivityManagerImpl) on each move to the foreground. */
    private static final class Foreground implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityStarted(Activity activity) {
            if (sStarted++ == 0) {
                AutofillManager afm = activity.getSystemService(AutofillManager.class);
                boolean on = afm.isEnabled() && afm.hasEnabledAutofillServices()
                        && afm.isAutofillSupported();
                Log.d(FixtureService.TAG, "foreground: autofill " + (on ? "on" : "off"));
            }
        }

        @Override
        public void onActivityStopped(Activity activity) {
            if (--sStarted == 0) {
                Log.d(FixtureService.TAG, "background");
            }
        }

        @Override
        public void onActivityCreated(Activity activity, Bundle savedInstanceState) {}

        @Override
        public void onActivityResumed(Activity activity) {}

        @Override
        public void onActivityPaused(Activity activity) {}

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle outState) {}

        @Override
        public void onActivityDestroyed(Activity activity) {}
    }
}
