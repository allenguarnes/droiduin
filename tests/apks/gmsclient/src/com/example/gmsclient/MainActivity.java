package com.example.gmsclient;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.ServiceConnection;
import android.database.Cursor;
import android.location.Location;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.common.internal.ConnectionInfo;
import com.google.android.gms.common.internal.GetServiceRequest;
import com.google.android.gms.common.internal.IGmsCallbacks;
import com.google.android.gms.common.internal.IGmsServiceBroker;
import com.google.android.gms.location.ILocationListener;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationSettingsRequest;
import com.google.android.gms.location.LocationSettingsResult;
import com.google.android.gms.location.internal.IGoogleLocationManagerService;
import com.google.android.gms.location.internal.ISettingsCallbacks;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Reaches Google Play services the way Google's client library does, written from its
 * protocol: binds the API's service action in com.google.android.gms (here the Clearcut
 * logger, which microG serves locally), asks the service broker for the API
 * (IGmsServiceBroker.getService with a GetServiceRequest) and gets the API's binder back in
 * IGmsCallbacks.onPostInitComplete. Then queries the Gservices provider as apps do (key prefixes). Logs D/GmsClient
 * lines, then finishes.
 *
 * <p>With {@code -Dgmsclient.location=1}, asks fused location instead (GoogleLocationManagerService,
 * the API's old listener calls): requests updates at high accuracy, logs the first fix (or none
 * within a few seconds), its last location, and removes the request.
 *
 * <p>With {@code -Dgmsclient.settings=1}, checks the location settings for a high-accuracy
 * request as SettingsClient.checkLocationSettings does (requestLocationSettingsDialog, the
 * dialog always shown when needed), logs microG's status, and when it needs the user starts
 * its resolution for a result (microG's "turn on device location" dialog) and logs the result
 * (within {@code gmsclient.wait} seconds, default 300).
 */
public class MainActivity extends Activity {
    private static final String TAG = "GmsClient";
    private static final String GMS = "com.google.android.gms";
    private static final String CLEARCUT_START = "com.google.android.gms.clearcut.service.START";
    /** GmsService.CLEARCUT_LOGGER. */
    private static final int CLEARCUT_LOGGER = 40;
    /** The client library version this client claims (as an app built with 12.4.51). */
    private static final int CLIENT_VERSION = 12451000;
    private static final String LOCATION_START =
            "com.google.android.location.internal.GoogleLocationManagerService.START";
    /** GmsService.GOOGLE_LOCATION_MANAGER. */
    private static final int LOCATION_MANAGER = 23;
    private static final Uri GSERVICES_PREFIX =
            Uri.parse("content://com.google.android.gsf.gservices/prefix");

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        new Thread(() -> {
            try {
                if (System.getProperty("gmsclient.location") != null) {
                    location();
                } else if (System.getProperty("gmsclient.settings") != null) {
                    settings();
                } else {
                    run();
                }
            } catch (Exception e) {
                Log.e(TAG, "failed", e);
            }
            Log.d(TAG, "done");
            runOnUiThread(this::finish);
        }, "gmsclient").start();
    }

    /** The API's binder from the service broker that action {@code action} binds; null if none. */
    private IBinder api(String action, int serviceId, ServiceConnection[] bound) throws Exception {
        BlockingQueue<IBinder> connected = new LinkedBlockingQueue<>();
        bound[0] = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                connected.add(service);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
            }
        };
        if (!bindService(new Intent(action).setPackage(GMS), bound[0], Context.BIND_AUTO_CREATE)) {
            return null;
        }
        IBinder broker = connected.poll(120, TimeUnit.SECONDS);
        if (broker == null) {
            return null;
        }
        BlockingQueue<IBinder[]> results = new LinkedBlockingQueue<>();
        IGmsServiceBroker.Stub.asInterface(broker).getService(new IGmsCallbacks.Stub() {
            @Override
            public void onPostInitComplete(int statusCode, IBinder binder, Bundle params) {
                results.add(new IBinder[] {binder});
            }

            @Override
            public void onAccountValidationComplete(int statusCode, Bundle params) {
            }

            @Override
            public void onPostInitCompleteWithConnectionInfo(int statusCode, IBinder binder,
                    ConnectionInfo info) {
                results.add(new IBinder[] {binder});
            }
        }, new GetServiceRequest(serviceId, CLIENT_VERSION, getPackageName()));
        IBinder[] api = results.poll(60, TimeUnit.SECONDS);
        return api == null ? null : api[0];
    }

    private void location() throws Exception {
        ServiceConnection[] conn = new ServiceConnection[1];
        IBinder binder = api(LOCATION_START, LOCATION_MANAGER, conn);
        Log.d(TAG, "location api " + (binder == null ? null : binder.getInterfaceDescriptor()));
        if (binder == null) {
            return;
        }
        IGoogleLocationManagerService location = IGoogleLocationManagerService.Stub.asInterface(binder);
        BlockingQueue<Location> fixes = new LinkedBlockingQueue<>();
        ILocationListener listener = new ILocationListener.Stub() {
            @Override
            public void onLocationChanged(Location fix) {
                fixes.add(fix);
            }

            @Override
            public void cancel() {
            }
        };
        long start = System.nanoTime();
        location.requestLocationUpdatesWithListener(
                new LocationRequest(LocationRequest.PRIORITY_HIGH_ACCURACY, 1000), listener);
        // A fix comes within a second or two when there is one to give.
        Location fix = fixes.poll(Long.getLong("gmsclient.wait", 10), TimeUnit.SECONDS);
        if (fix != null) {
            Log.i(TAG, "first fix in " + (System.nanoTime() - start) / 1_000_000 + " ms");
        }
        Log.d(TAG, "location fix " + describe(fix));
        Log.d(TAG, "location last " + describe(location.getLastLocation()));
        location.removeLocationUpdatesWithListener(listener);
        unbindService(conn[0]);
    }

    private final BlockingQueue<Integer> mResults = new LinkedBlockingQueue<>();

    private void settings() throws Exception {
        ServiceConnection[] conn = new ServiceConnection[1];
        IBinder binder = api(LOCATION_START, LOCATION_MANAGER, conn);
        if (binder == null) {
            Log.d(TAG, "settings api none");
            return;
        }
        BlockingQueue<LocationSettingsResult> answers = new LinkedBlockingQueue<>();
        IGoogleLocationManagerService.Stub.asInterface(binder).requestLocationSettingsDialog(
                new LocationSettingsRequest(Collections.singletonList(
                        new LocationRequest(LocationRequest.PRIORITY_HIGH_ACCURACY, 1000)), true),
                new ISettingsCallbacks.Stub() {
                    @Override
                    public void onLocationSettingsResult(LocationSettingsResult result) {
                        answers.add(result);
                    }
                }, getPackageName());
        LocationSettingsResult answer = answers.poll(60, TimeUnit.SECONDS);
        unbindService(conn[0]);
        if (answer == null) {
            Log.d(TAG, "settings no answer");
            return;
        }
        Log.d(TAG, "settings status " + answer.statusCode + " resolution "
                + (answer.resolution != null));
        if (answer.resolution == null) {
            return;
        }
        runOnUiThread(() -> {
            try {
                startIntentSenderForResult(answer.resolution.getIntentSender(), 1, null, 0, 0, 0);
            } catch (IntentSender.SendIntentException e) {
                Log.e(TAG, "resolution not started", e);
                mResults.add(Integer.MIN_VALUE);
            }
        });
        Integer result = mResults.poll(Long.getLong("gmsclient.wait", 300), TimeUnit.SECONDS);
        Log.d(TAG, "settings resolution result " + result);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        mResults.add(resultCode);
    }

    private static String describe(Location l) {
        return l == null ? "none" : String.format(java.util.Locale.ROOT, "%.4f,%.4f",
                l.getLatitude(), l.getLongitude());
    }

    private void run() throws Exception {
        BlockingQueue<IBinder> connected = new LinkedBlockingQueue<>();
        ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                Log.d(TAG, "connected " + name.flattenToShortString());
                connected.add(service);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                Log.d(TAG, "disconnected " + name.flattenToShortString());
            }
        };
        long start = System.nanoTime();
        boolean bound = bindService(new Intent(CLEARCUT_START).setPackage(GMS), conn,
                Context.BIND_AUTO_CREATE);
        Log.d(TAG, "bind " + bound);
        IBinder broker = connected.poll(120, TimeUnit.SECONDS);
        if (broker == null) {
            Log.d(TAG, "bind timed out");
            return;
        }
        Log.i(TAG, "bound in " + (System.nanoTime() - start) / 1_000_000 + " ms");
        Log.d(TAG, "broker " + broker.getInterfaceDescriptor() + " remote="
                + !(broker instanceof Binder));

        IGmsServiceBroker gms = IGmsServiceBroker.Stub.asInterface(broker);
        BlockingQueue<String> results = new LinkedBlockingQueue<>();
        IGmsCallbacks callbacks = new IGmsCallbacks.Stub() {
            @Override
            public void onPostInitComplete(int statusCode, IBinder binder, Bundle params) {
                String[] from = getPackageManager().getPackagesForUid(Binder.getCallingUid());
                String descriptor;
                try {
                    descriptor = binder == null ? null : binder.getInterfaceDescriptor();
                } catch (RemoteException e) {
                    descriptor = e.toString();
                }
                results.add("onPostInitComplete " + statusCode + " " + descriptor + " from="
                        + Arrays.toString(from) + " remote="
                        + (binder != null && !(binder instanceof Binder)));
            }

            @Override
            public void onAccountValidationComplete(int statusCode, Bundle params) {
                results.add("onAccountValidationComplete " + statusCode);
            }

            @Override
            public void onPostInitCompleteWithConnectionInfo(int statusCode, IBinder binder,
                    ConnectionInfo info) {
                results.add("onPostInitCompleteWithConnectionInfo " + statusCode);
            }
        };
        start = System.nanoTime();
        gms.getService(callbacks, new GetServiceRequest(CLEARCUT_LOGGER, CLIENT_VERSION,
                getPackageName()));
        String result = results.poll(60, TimeUnit.SECONDS);
        Log.i(TAG, "getService in " + (System.nanoTime() - start) / 1_000_000 + " ms");
        Log.d(TAG, "clearcut " + result);

        unbindService(conn);

        // microG answers null when nothing matches (its store is empty until check-in).
        for (String prefix : new String[] {"droiduin:", "missing:"}) {
            try (Cursor c = getContentResolver().query(GSERVICES_PREFIX, null, null,
                    new String[] {prefix}, null)) {
                StringBuilder rows = new StringBuilder();
                while (c != null && c.moveToNext()) {
                    rows.append(' ').append(c.getString(0)).append('=').append(c.getString(1));
                }
                Log.d(TAG, "gservices " + prefix + " " + (c == null ? "null"
                        : Arrays.toString(c.getColumnNames()) + rows));
            }
        }
    }
}
