package dev.wander.android.opentagviewer.ui.maps;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.VisibleForTesting;

import com.google.android.material.snackbar.Snackbar;

import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import dev.wander.android.opentagviewer.R;

/**
 * 地图提供商工厂类
 * 根据用户设置创建对应的地图提供商实例
 */
public class MapProviderFactory {
    private static final String TAG = MapProviderFactory.class.getSimpleName();
    
    public static final String PROVIDER_GOOGLE = "google";
    public static final String PROVIDER_AMAP = "amap";
    public static final String PROVIDER_OSM = "osm";
    public static final String PROVIDER_MAPLIBRE = "maplibre";
    
    /**
     * 创建地图提供商实例
     * @param providerType 提供商类型 ("google" 或 "amap")
     * @return 地图提供商实例
     */
    /**
     * A provider to hand out instead of a real one, or null in production.
     *
     * <p><b>The reason this hook exists.</b> The instrumented tests run on the {@code aosp-atd}
     * managed device, which carries no Play Services - so a screen that builds a real map cannot
     * start there at all, and {@code MapsActivity} has therefore never been launched by a test.
     * The map, the tag carousel, history and delete are the most-used parts of the app and the
     * least covered.
     *
     * <p>Rule 7 is what makes this cheap: providers are already behind {@link IMapProvider}, so a
     * fake is another implementation rather than a change to the screens.
     */
    private static Supplier<IMapProvider> replacement = null;

    @VisibleForTesting
    public static void replaceWith(final Supplier<IMapProvider> factory) {
        replacement = factory;
    }

    /** Put the real ones back. Call from a teardown, or the next test inherits the fake. */
    @VisibleForTesting
    public static void reset() {
        replacement = null;
    }

    /**
     * Values the Maps key takes in a build that has no real one, so Google would draw an empty
     * grey map. {@code DEFAULT_API_KEY} comes from {@code local.defaults.properties} when there is
     * no {@code secrets.properties}; {@code maps_key_default_value} is what
     * {@code build-debug.yml} writes when the repository secret is unavailable, as on fork PRs.
     */
    private static final Set<String> PLACEHOLDER_KEYS = Set.of("DEFAULT_API_KEY", "maps_key_default_value");

    private static final int CRASH_MESSAGE_SHOWN_FOR_MS = 10_000;

    /**
     * The provider to actually use. A build without a usable Google Maps key gets OpenStreetMap,
     * which needs none, instead of a map that cannot load. So does a phone where MapLibre took the
     * app down the last time it was started, with a message saying so.
     */
    public static String effectiveProvider(final Activity activity, final String providerType) {
        final String provider = providerFor(providerType, googleMapsKey(activity));
        final String usable = unlessItCrashed(provider, MapLibreMapProvider.startGuard(activity));
        if (!Objects.equals(usable, provider)) {
            Log.w(TAG, provider + " did not survive its last start; using " + usable);
            Snackbar.make(activity.findViewById(android.R.id.content),
                            R.string.map_provider_crashed, CRASH_MESSAGE_SHOWN_FOR_MS)
                    .setTextMaxLines(5)
                    .show();
        }
        return usable;
    }

    /** {@link #effectiveProvider} for a provider that may have crashed. The saved setting stays. */
    static String unlessItCrashed(final String provider, final MapStartGuard mapLibreGuard) {
        return PROVIDER_MAPLIBRE.equals(provider) && mapLibreGuard.previousStartCrashed()
                ? PROVIDER_OSM : provider;
    }

    /**
     * The user picked this provider, so a crash it is remembered for no longer counts.
     *
     * @return whether there was one, which means another map is being shown in its place
     */
    public static boolean tryAgain(final Context context, final String providerType) {
        return PROVIDER_MAPLIBRE.equals(providerType) && MapLibreMapProvider.startGuard(context).forget();
    }

    private static String googleMapsKey(final Context context) {
        try {
            final Bundle meta = context.getPackageManager().getApplicationInfo(
                    context.getPackageName(), PackageManager.GET_META_DATA).metaData;
            return meta == null ? null : meta.getString("com.google.android.geo.API_KEY");
        } catch (final Exception e) {
            Log.w(TAG, "Could not read the Maps API key; treating it as absent", e);
            return null;
        }
    }

    /** {@link #effectiveProvider} once the key has been read. */
    static String providerFor(final String providerType, final String googleMapsKey) {
        if (PROVIDER_AMAP.equals(providerType) || PROVIDER_OSM.equals(providerType)
                || PROVIDER_MAPLIBRE.equals(providerType)) {
            return providerType;
        }
        // Google, unset or unknown - all of which create() turns into Google Maps.
        if (googleMapsKey == null || googleMapsKey.isBlank() || PLACEHOLDER_KEYS.contains(googleMapsKey)) {
            Log.w(TAG, "No usable Google Maps key in this build; using OpenStreetMap");
            return PROVIDER_OSM;
        }
        return providerType;
    }

    public static IMapProvider create(String providerType) {
        if (replacement != null) {
            Log.d(TAG, "Creating a substituted map provider");
            return replacement.get();
        }

        if (providerType == null || providerType.isEmpty() || PROVIDER_GOOGLE.equals(providerType)) {
            Log.d(TAG, "Creating Google Maps provider");
            return new GoogleMapProvider();
        } else if (PROVIDER_AMAP.equals(providerType)) {
            Log.d(TAG, "Creating AMap provider");
            return new AMapProvider();
        } else if (PROVIDER_OSM.equals(providerType)) {
            Log.d(TAG, "Creating OpenStreetMap provider");
            return new OsmMapProvider();
        } else if (PROVIDER_MAPLIBRE.equals(providerType)) {
            Log.d(TAG, "Creating MapLibre provider");
            return new MapLibreMapProvider();
        } else {
            Log.w(TAG, "Unknown provider type: " + providerType + ", defaulting to Google Maps");
            return new GoogleMapProvider();
        }
    }
}

