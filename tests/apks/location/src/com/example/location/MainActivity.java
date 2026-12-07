package com.example.location;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Criteria;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import java.util.Locale;

/**
 * Logs the location providers and some AOSP Location math, and the settings states microG's
 * location settings check reads ({@code DetailedLocationSettingsStates}: the gps and network
 * providers, the app's permissions by package name). When a provider is enabled it takes one
 * update (gps with fine location, else network), removes its listener, and asks for the current
 * location before finishing. With none, it asks for updates anyway (none come), then does what
 * microG's dialog does on OK: starts the location settings for a result, and logs the result
 * and whether location is on afterwards. With {@code -Dlocation.stay=1} it stays open after
 * "done" (for a permission revoke).
 */
public class MainActivity extends Activity {
    static final String TAG = "Location";

    private LocationManager mLm;
    private String mProvider;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        mLm = getSystemService(LocationManager.class);
        boolean fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        mProvider = fine ? LocationManager.GPS_PROVIDER : LocationManager.NETWORK_PROVIDER;
        Log.d(TAG, "providers all=" + mLm.getAllProviders() + " enabled=" + mLm.getProviders(true)
                + " location=" + mLm.isLocationEnabled());
        Criteria criteria = new Criteria();
        criteria.setAccuracy(Criteria.ACCURACY_FINE);
        Log.d(TAG, "best=" + mLm.getBestProvider(criteria, true) + " last="
                + mLm.getLastKnownLocation(mProvider));

        // Eiffel Tower to Big Ben.
        float[] results = new float[2];
        Location.distanceBetween(48.8584, 2.2945, 51.5007, -0.1246, results);
        Log.d(TAG, String.format(Locale.ROOT, "distance=%.0f bearing=%.2f convert=%s", results[0],
                results[1], Location.convert(48.8584, Location.FORMAT_SECONDS)));

        PackageManager pm = getPackageManager();
        Log.d(TAG, "states gps=" + mLm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                + " network=" + mLm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                + " fine=" + (pm.checkPermission(Manifest.permission.ACCESS_FINE_LOCATION,
                        getPackageName()) == PackageManager.PERMISSION_GRANTED)
                + " coarse=" + (pm.checkPermission(Manifest.permission.ACCESS_COARSE_LOCATION,
                        getPackageName()) == PackageManager.PERMISSION_GRANTED));

        if (mLm.getProviders(true).isEmpty()) {
            LocationListener none = l -> Log.d(TAG, "unexpected fix " + describe(l));
            mLm.requestLocationUpdates(mProvider, 1000, 0, none);
            mLm.removeUpdates(none);
            startActivityForResult(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), 1);
            return;
        }
        mLm.requestLocationUpdates(mProvider, 1000, 0, new LocationListener() {
            @Override
            public void onLocationChanged(Location l) {
                Log.d(TAG, "fix " + describe(l));
                mLm.removeUpdates(this);
                Location last = mLm.getLastKnownLocation(mProvider);
                Log.d(TAG, "last " + describe(last));
                mLm.getCurrentLocation(mProvider, null, getMainExecutor(), current -> {
                    Log.d(TAG, "current " + describe(current));
                    Log.d(TAG, "done");
                    if (System.getProperty("location.stay") == null) {
                        finish();
                    }
                });
            }
        });
        Log.d(TAG, "requested " + mProvider);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        Log.d(TAG, "settings result=" + resultCode + " location=" + mLm.isLocationEnabled());
        Log.d(TAG, "done");
        finish();
    }

    static String describe(Location l) {
        return String.format(Locale.ROOT,
                "%s %.4f,%.4f acc=%.0f alt=%s speed=%b bearing=%b time=%d satellites=%s",
                l.getProvider(), l.getLatitude(), l.getLongitude(), l.getAccuracy(),
                l.hasAltitude() ? String.valueOf(l.getAltitude()) : "none", l.hasSpeed(),
                l.hasBearing(), l.getTime(),
                l.getExtras() == null ? "none" : String.valueOf(l.getExtras().getInt("satellites")));
    }
}
