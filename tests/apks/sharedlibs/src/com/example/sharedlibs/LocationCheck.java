package com.example.sharedlibs;

import android.content.Context;
import android.location.Location;
import android.location.provider.ProviderProperties;
import android.os.WorkSource;

import com.android.location.provider.LocationProviderBase;
import com.android.location.provider.ProviderPropertiesUnbundled;
import com.android.location.provider.ProviderRequestUnbundled;

/** A network location provider as microG makes one, from com.android.location.provider. */
final class LocationCheck {
    private LocationCheck() {}

    static String run(Context context) {
        ProviderPropertiesUnbundled properties = ProviderPropertiesUnbundled.create(true, false,
                false, false, true, true, true, ProviderProperties.POWER_USAGE_LOW,
                ProviderProperties.ACCURACY_COARSE);
        LocationProviderBase provider = new LocationProviderBase(context, "test", properties) {
            @Override
            protected void onSetRequest(ProviderRequestUnbundled request, WorkSource source) {}
        };
        provider.setAllowed(false);
        provider.reportLocation(new Location("network"));
        ProviderProperties p = properties.getProviderProperties();
        return "location provider binder=" + (provider.getBinder() != null)
                + " allowed=" + provider.isAllowed() + " network=" + p.hasNetworkRequirement()
                + " power=" + p.getPowerUsage() + " accuracy=" + p.getAccuracy();
    }
}
