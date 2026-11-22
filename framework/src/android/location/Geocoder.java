package android.location;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * No geocoding backend: {@link #isPresent()} is false, as on devices without a geocoder
 * service. The blocking lookups throw {@link IOException}, the listener ones report an error,
 * like AOSP without a provider.
 */
public final class Geocoder {
    private static final String NOT_AVAILABLE = "Service not Available";

    public Geocoder(android.content.Context context) {
        this(context, Locale.getDefault());
    }

    public Geocoder(android.content.Context context, Locale locale) {
        if (locale == null) throw new NullPointerException("locale");
    }

    public static boolean isPresent() {
        return false;
    }

    public List<Address> getFromLocation(double latitude, double longitude, int maxResults)
            throws IOException {
        throw new IOException(NOT_AVAILABLE);
    }

    public void getFromLocation(double latitude, double longitude, int maxResults,
            GeocodeListener listener) {
        listener.onError(NOT_AVAILABLE);
    }

    public List<Address> getFromLocationName(String locationName, int maxResults)
            throws IOException {
        throw new IOException(NOT_AVAILABLE);
    }

    public void getFromLocationName(String locationName, int maxResults,
            GeocodeListener listener) {
        listener.onError(NOT_AVAILABLE);
    }

    public List<Address> getFromLocationName(String locationName, int maxResults,
            double lowerLeftLatitude, double lowerLeftLongitude, double upperRightLatitude,
            double upperRightLongitude) throws IOException {
        throw new IOException(NOT_AVAILABLE);
    }

    public void getFromLocationName(String locationName, int maxResults,
            double lowerLeftLatitude, double lowerLeftLongitude, double upperRightLatitude,
            double upperRightLongitude, GeocodeListener listener) {
        listener.onError(NOT_AVAILABLE);
    }

    public interface GeocodeListener {
        void onGeocode(List<Address> addresses);

        default void onError(String errorMessage) {
        }
    }
}
