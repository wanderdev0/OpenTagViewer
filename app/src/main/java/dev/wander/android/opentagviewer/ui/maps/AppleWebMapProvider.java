package dev.wander.android.opentagviewer.ui.maps;

import static android.Manifest.permission.ACCESS_COARSE_LOCATION;
import static android.Manifest.permission.ACCESS_FINE_LOCATION;
import static android.content.pm.PackageManager.PERMISSION_GRANTED;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.annotation.VisibleForTesting;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import com.google.android.material.snackbar.Snackbar;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.db.datastore.UserSettingsDataStore;
import dev.wander.android.opentagviewer.db.repo.UserSettingsRepository;
import dev.wander.android.opentagviewer.db.repo.model.UserSettings;
import dev.wander.android.opentagviewer.ui.extensions.AppAutoCompleteTextView;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;

/**
 * iOS Maps, as Apple's public web page draws it: a {@link WebView} on {@code maps.apple.com}.
 *
 * <p>No API key and no account. The page creates its own map; {@code assets/apple_web_map.js} takes
 * hold of that map, hides the page's own search and buttons, and puts this app's pins and lines
 * on it with the map's own objects, so they move with it exactly. This class keeps what should be on the map and
 * tells the script about it.
 *
 * <p><b>It depends on a page nobody promised would stay the same.</b> If Apple changes how the page
 * makes its map, the script reports it through {@link Bridge#onFailed}, and a message takes the place
 * of the map, as it does without network, with the other maps to switch to. Nothing else in the app
 * depends on this class, so the other providers are unaffected.
 *
 * <p><b>The app does not wait for the page.</b> It is told the map is ready straight away, because
 * the history screen loads its day from there and has that day to show with or without a map. What
 * it asks for in the meantime is kept and sent once the page is there.
 *
 * <p><b>Everything on the map is kept here as well as in the page</b>, because the page can go away
 * under a running app: Android may end a WebView's renderer process to get memory back. The view is
 * then rebuilt and {@link #sendEverything} puts the map back as it was.
 *
 * <p>Coordinates are WGS84 and zoom levels mean what they mean on Google Maps, so a camera position
 * saved with one provider opens the same view with the other.
 */
public class AppleWebMapProvider implements IMapProvider, DefaultLifecycleObserver, LocationListener {
    private static final String TAG = AppleWebMapProvider.class.getSimpleName();

    private static final String HOST = "maps.apple.com";
    private static final String PAGE = "https://" + HOST + "/";
    private static final String BRIDGE = "OtvMapBridge";
    private static final String SCRIPT = "apple_web_map.js";

    private static final int DEFAULT_PIN_COLOR = 0xFFEA4335;
    private static final long LOCATION_INTERVAL_MS = 2000;
    private static final float LOCATION_DISTANCE_M = 2;
    private static final int MESSAGE_MARGIN_DP = 32;
    private static final int NO_WEBVIEW_MESSAGE_SHOWN_FOR_MS = 10_000;

    private final Handler main = new Handler(Looper.getMainLooper());

    private final Map<String, JSONObject> markers = new LinkedHashMap<>();
    private final Map<String, JSONObject> polylines = new LinkedHashMap<>();
    private final Map<String, Runnable> cameraCallbacks = new HashMap<>();
    private int nextCameraCallback = 0;

    private final Function<Context, WebView> webViews;

    private Activity activity;
    private ViewGroup container;
    private WebView webView;
    private View failedMessage;
    private UserSettingsRepository settings;
    private String chosenMap;
    private LocationManager locationManager;
    private float density = 1;

    private OnMapClickListener onMapClickListener;
    private OnMarkerClickListener onMarkerClickListener;

    private volatile boolean ready = false;
    private boolean loadFailed = false;
    private boolean resumed = false;
    private boolean destroyed = false;

    private MapStyle mapStyle = MapStyle.FOLLOW_SYSTEM;
    private boolean rotateGesturesEnabled = true;
    private boolean compassEnabled = true;
    private boolean myLocationEnabled = false;
    private Location myLocation;
    private int[] padding = {0, 0, 0, 0};
    private CameraPosition camera;

    public AppleWebMapProvider() {
        this(WebView::new);
    }

    @VisibleForTesting
    AppleWebMapProvider(final Function<Context, WebView> webViews) {
        this.webViews = webViews;
    }

    /**
     * Whether this phone has a WebView. Before Android 8 there is no asking, so there it counts as
     * present, and {@link #initialize} deals with one that turns out not to be.
     *
     * <p>The package Android names is not enough: it goes on naming one that has been removed. When
     * that one cannot be found, asking the WebView for anything tells for certain, because it has
     * to be loaded for that. Not done first, since loading it takes a moment.
     */
    public static boolean isAvailable(final Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return true;
        }
        final PackageInfo current = WebView.getCurrentWebViewPackage();
        if (current == null) {
            return false;
        }
        try {
            if (context.getPackageManager().getApplicationInfo(current.packageName, 0).enabled) {
                return true;
            }
        } catch (final PackageManager.NameNotFoundException e) {
            Log.w(TAG, "Android's WebView is " + current.packageName + ", which is not there to be seen");
        }
        try {
            WebSettings.getDefaultUserAgent(context);
            return true;
        } catch (final RuntimeException e) {
            Log.w(TAG, "No usable WebView on this phone", e);
            return false;
        }
    }

    @Override
    public void initialize(Activity activity, int containerViewId, OnMapReadyCallback callback) {
        this.activity = activity;
        this.density = activity.getResources().getDisplayMetrics().density;
        this.locationManager = (LocationManager) activity.getSystemService(Context.LOCATION_SERVICE);
        this.settings = new UserSettingsRepository(
                UserSettingsDataStore.getInstance(activity.getApplicationContext()));
        this.chosenMap = this.settings.getUserSettings().getMapProvider();
        this.container = activity.findViewById(containerViewId);
        if (this.container == null) {
            Log.e(TAG, "Container view not found for id: " + containerViewId);
            return;
        }

        if (!this.createWebView()) {
            // The screens take their provider from the callback, so this one can hand over to another.
            Snackbar.make(this.container, R.string.map_provider_apple_web_no_webview,
                    NO_WEBVIEW_MESSAGE_SHOWN_FOR_MS).setTextMaxLines(5).show();
            new OsmMapProvider().initialize(activity, containerViewId, callback);
            return;
        }

        // Not the onResume/onPause/onDestroy of IMapProvider: the history screen calls those for
        // AMap alone.
        if (activity instanceof LifecycleOwner) {
            ((LifecycleOwner) activity).getLifecycle().addObserver(this);
        }
        if (callback != null) {
            callback.onMapReady(this);
        }
    }

    /**
     * Put a new page in the container.
     *
     * @return false on a phone whose WebView is missing or turned off, where making one throws
     */
    // The page is Apple's own over HTTPS and shouldOverrideUrlLoading keeps the view on it, so the
    // bridge - which can only report taps and camera positions - is never given to another site.
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private boolean createWebView() {
        this.ready = false;
        this.loadFailed = false;

        final WebView view;
        try {
            view = this.webViews.apply(this.activity);
        } catch (final RuntimeException e) {
            Log.e(TAG, "No usable WebView on this phone", e);
            return false;
        }
        final WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setGeolocationEnabled(false);
        view.addJavascriptInterface(new Bridge(), BRIDGE);
        view.setWebViewClient(new PageClient());

        this.webView = view;
        this.container.addView(view, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        view.loadUrl(PAGE);
        return true;
    }

    /**
     * Say why there is no map, over what is by now a browser's error page or a page without a map in
     * it, and offer the maps that can be used instead.
     *
     * @param reasonOnline what it means when the phone does have a connection
     */
    private void showFailed(@StringRes final int reasonOnline) {
        this.loadFailed = true;
        if (this.failedMessage == null) {
            this.failedMessage = this.activity.getLayoutInflater()
                    .inflate(R.layout.map_unavailable, this.container, false);
            this.container.addView(this.failedMessage);
            this.padFailedMessage();

            final Map<String, String> others = this.otherMaps();
            final AppAutoCompleteTextView dropdown =
                    this.failedMessage.findViewById(R.id.map_unavailable_dropdown);
            dropdown.setSimpleItems(others.keySet().toArray(new String[0]));
            dropdown.setOnItemClickListener((parent, row, position, id) ->
                    this.switchTo(others.get(parent.getItemAtPosition(position).toString())));
        }
        this.failedMessage.<TextView>findViewById(R.id.map_unavailable_reason)
                .setText(this.isOnline() ? reasonOnline : R.string.map_provider_apple_web_offline);
        this.failedMessage.bringToFront();
    }

    /** The maps that work without setting anything up first: the name of each, and the provider. */
    private Map<String, String> otherMaps() {
        final Map<String, String> maps = new LinkedHashMap<>();
        if (MapProviderFactory.PROVIDER_GOOGLE.equals(MapProviderFactory.effectiveProvider(
                this.activity, MapProviderFactory.PROVIDER_GOOGLE))) {
            maps.put(this.activity.getString(R.string.map_provider_google), MapProviderFactory.PROVIDER_GOOGLE);
        }
        if (this.settings.getUserSettings().hasAmapApiKey()) {
            maps.put(this.activity.getString(R.string.map_provider_amap), MapProviderFactory.PROVIDER_AMAP);
        }
        maps.put(this.activity.getString(R.string.map_provider_osm), MapProviderFactory.PROVIDER_OSM);
        return maps;
    }

    /** The same as choosing it in Settings: save it, then build the screen again with it. */
    private void switchTo(final String provider) {
        final UserSettings changed = this.settings.getUserSettings();
        changed.setMapProvider(provider);
        final var async = this.settings.storeUserSettings(changed)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(this.activity::recreate,
                        error -> Log.e(TAG, "Could not save the map provider", error));
    }

    private boolean isOnline() {
        final ConnectivityManager connectivity = this.activity.getSystemService(ConnectivityManager.class);
        final Network network = connectivity.getActiveNetwork();
        final NetworkCapabilities can = network == null ? null : connectivity.getNetworkCapabilities(network);
        return can != null && can.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    /** Keeps the message in the part of the map the app's own sheets and cards leave free. */
    private void padFailedMessage() {
        if (this.failedMessage != null) {
            final int margin = Math.round(MESSAGE_MARGIN_DP * this.density);
            this.failedMessage.setPadding(this.padding[0] + margin, this.padding[1] + margin,
                    this.padding[2] + margin, this.padding[3] + margin);
        }
    }

    private void hideFailed() {
        if (this.failedMessage != null) {
            this.container.removeView(this.failedMessage);
            this.failedMessage = null;
        }
    }

    private final class PageClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            final Uri url = request.getUrl();
            if (!request.isForMainFrame() || ("https".equals(url.getScheme()) && HOST.equals(url.getHost()))) {
                return false;
            }
            // The page's legal links. Only from a tap: the page does not get to open a browser.
            if (request.hasGesture() && "https".equals(url.getScheme())) {
                try {
                    activity.startActivity(new Intent(Intent.ACTION_VIEW, url));
                } catch (final ActivityNotFoundException e) {
                    Log.w(TAG, "No browser to open " + url, e);
                }
            }
            return true;
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (view != webView || loadFailed) {
                return;
            }
            try (InputStream script = activity.getAssets().open(SCRIPT)) {
                view.evaluateJavascript(read(script), null);
            } catch (final IOException e) {
                Log.e(TAG, "Could not read " + SCRIPT, e);
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame()) {
                Log.w(TAG, "Could not load " + PAGE + ": " + error.getDescription());
                showFailed(R.string.map_provider_apple_web_unreachable);
            }
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            Log.w(TAG, "The page's process ended; loading it again");
            if (view == webView && !destroyed) {
                removeWebView();
                if (!createWebView()) {
                    showFailed(R.string.map_provider_needs_webview);
                }
            }
            // Returning false would end this app's process as well.
            return true;
        }
    }

    private static String read(final InputStream stream) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        int count;
        while ((count = stream.read(buffer)) != -1) {
            out.write(buffer, 0, count);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** What the page calls. These arrive on a thread of the WebView's, hence the handler. */
    private final class Bridge {
        @JavascriptInterface
        public void onReady() {
            main.post(AppleWebMapProvider.this::onPageReady);
        }

        @JavascriptInterface
        public void onFailed(final String reason) {
            Log.e(TAG, "The iOS Maps page could not be used: " + reason);
            main.post(() -> showFailed(R.string.map_provider_apple_web_changed));
        }

        @JavascriptInterface
        public void onPinTap(final String id) {
            main.post(() -> {
                if (onMarkerClickListener != null) {
                    onMarkerClickListener.onMarkerClick(id);
                }
            });
        }

        @JavascriptInterface
        public void onMapTap(final double latitude, final double longitude) {
            main.post(() -> {
                if (onMapClickListener != null) {
                    onMapClickListener.onMapClick(latitude, longitude);
                }
            });
        }

        @JavascriptInterface
        public void onCamera(final double latitude, final double longitude, final double zoom) {
            main.post(() -> {
                // Until then it is the page's own opening view, not one of ours.
                if (ready) {
                    camera = new CameraPosition(latitude, longitude, (float) zoom);
                }
            });
        }

        @JavascriptInterface
        public void onCameraDone(final String token) {
            main.post(() -> {
                final Runnable callback = cameraCallbacks.remove(token);
                if (callback != null) {
                    callback.run();
                }
            });
        }
    }

    /** The app is not told; it has no reason to care. The live test does. */
    @VisibleForTesting
    boolean hasPage() {
        return this.ready;
    }

    private void onPageReady() {
        if (this.destroyed || this.ready) {
            return;
        }
        this.ready = true;
        this.hideFailed();
        this.sendEverything();
    }

    private void sendEverything() {
        this.sendStyle();
        this.sendPadding();
        this.call("setRotation", this.rotateGesturesEnabled);
        this.call("setCompass", this.compassEnabled);
        if (this.camera != null) {
            this.sendCamera(this.camera.getLatitude(), this.camera.getLongitude(),
                    this.camera.getZoom(), false, null);
        }
        this.polylines.values().forEach(line -> this.call("setLine", line));
        this.markers.values().forEach(pin -> this.call("setPin", pin));
        this.sendMyLocation();
    }

    private void call(final String function, final Object... arguments) {
        if (!this.ready || this.webView == null) {
            return;
        }
        final StringBuilder script = new StringBuilder("window.otvMap.").append(function).append('(');
        for (int i = 0; i < arguments.length; i++) {
            final Object argument = arguments[i];
            script.append(i == 0 ? "" : ",")
                    .append(argument instanceof String
                            ? JSONObject.quote((String) argument)
                            : String.valueOf(argument));
        }
        this.webView.evaluateJavascript(script.append(')').toString(), null);
    }

    @Override
    public void setMapStyle(MapStyle mapStyle) {
        this.mapStyle = mapStyle == null ? MapStyle.FOLLOW_SYSTEM : mapStyle;
        this.sendStyle();
    }

    private void sendStyle() {
        final int night = this.activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        this.call("setDark", this.mapStyle == MapStyle.DARK
                || (this.mapStyle == MapStyle.FOLLOW_SYSTEM && night == Configuration.UI_MODE_NIGHT_YES));
    }

    @Override
    public String addMarker(MapMarker marker) {
        final Bitmap icon = this.iconOf(marker);
        try {
            final JSONObject pin = new JSONObject()
                    .put("id", marker.getId())
                    .put("lat", marker.getLatitude())
                    .put("lon", marker.getLongitude())
                    .put("icon", dataUrl(icon, marker.getAlpha()))
                    .put("width", icon.getWidth() / this.density)
                    .put("height", icon.getHeight() / this.density)
                    .put("z", marker.getZIndex())
                    .put("visible", marker.isVisible());
            this.markers.put(marker.getId(), pin);
            this.call("setPin", pin);
        } catch (final JSONException e) {
            // Only for a coordinate that is not a number, which has no place on a map.
            Log.e(TAG, "Not a position that can be shown: markerId=" + marker.getId(), e);
        }
        return marker.getId();
    }

    /** The marker's own picture, or this app's pin with nothing in it for one that brought none. */
    private Bitmap iconOf(final MapMarker marker) {
        final Resources resources = this.activity.getResources();
        if (marker.getIconBitmap() != null) {
            return marker.getIconBitmap();
        }
        if (marker.getIconResourceId() != 0) {
            return VectorImageGeneratorUtil.vectorToBitmap(resources, marker.getIconResourceId());
        }
        return VectorImageGeneratorUtil.makeMarker(resources, "", DEFAULT_PIN_COLOR);
    }

    /** The page's pins have no opacity of their own, so it goes into the picture. */
    private static String dataUrl(final Bitmap bitmap, final float alpha) {
        Bitmap picture = bitmap;
        if (alpha < 1) {
            picture = Bitmap.createBitmap(bitmap.getWidth(), bitmap.getHeight(), Bitmap.Config.ARGB_8888);
            final Paint paint = new Paint();
            paint.setAlpha(Math.round(alpha * 255));
            new Canvas(picture).drawBitmap(bitmap, 0, 0, paint);
        }
        final ByteArrayOutputStream png = new ByteArrayOutputStream();
        picture.compress(Bitmap.CompressFormat.PNG, 100, png);
        return "data:image/png;base64," + Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP);
    }

    @Override
    public void removeMarker(String markerId) {
        if (this.markers.remove(markerId) != null) {
            this.call("removePin", markerId);
        }
    }

    @Override
    public void setMarkerZIndex(String markerId, float zIndex) {
        final JSONObject pin = this.markers.get(markerId);
        if (pin == null) {
            Log.d(TAG, "No marker to re-order for markerId=" + markerId);
            return;
        }
        try {
            pin.put("z", zIndex);
            this.call("setPinZ", markerId, zIndex);
        } catch (final JSONException e) {
            Log.e(TAG, "Not a usable zIndex: " + zIndex, e);
        }
    }

    @Override
    public void clearMarkers() {
        this.markers.keySet().forEach(id -> this.call("removePin", id));
        this.markers.clear();
    }

    @Override
    public String addPolyline(MapPolyline polyline) {
        try {
            final JSONArray points = new JSONArray();
            for (final MapPolyline.LatLng point : polyline.getPoints()) {
                points.put(new JSONArray().put(point.getLatitude()).put(point.getLongitude()));
            }
            final JSONObject line = new JSONObject()
                    .put("id", polyline.getId())
                    .put("points", points)
                    // The page takes the opacity separately.
                    .put("color", String.format(Locale.ROOT, "#%06x", polyline.getColor() & 0xFFFFFF))
                    .put("alpha", polyline.isVisible()
                            ? polyline.getAlpha() * Color.alpha(polyline.getColor()) / 255f : 0)
                    .put("width", polyline.getWidth() / this.density);
            if (polyline.isDotted()) {
                final float[] pattern = polyline.getPattern() != null
                        ? polyline.getPattern() : new float[]{10f, 10f};
                final JSONArray dash = new JSONArray();
                for (final float length : pattern) {
                    dash.put(length / this.density);
                }
                line.put("dash", dash);
            }
            this.polylines.put(polyline.getId(), line);
            this.call("setLine", line);
        } catch (final JSONException e) {
            Log.e(TAG, "Not a line that can be shown: polylineId=" + polyline.getId(), e);
        }
        return polyline.getId();
    }

    @Override
    public void removePolyline(String polylineId) {
        if (this.polylines.remove(polylineId) != null) {
            this.call("removeLine", polylineId);
        }
    }

    @Override
    public void clearPolylines() {
        this.polylines.keySet().forEach(id -> this.call("removeLine", id));
        this.polylines.clear();
    }

    @Override
    public void moveCamera(double latitude, double longitude, float zoom) {
        this.camera = new CameraPosition(latitude, longitude, zoom);
        this.sendCamera(latitude, longitude, zoom, false, null);
    }

    @Override
    public void animateCamera(double latitude, double longitude, float zoom, Runnable callback) {
        if (!this.ready) {
            // There is nothing to animate yet. The page opens here once it is loaded.
            this.camera = new CameraPosition(latitude, longitude, zoom);
            if (callback != null) {
                this.main.post(callback);
            }
            return;
        }
        String token = null;
        if (callback != null) {
            token = String.valueOf(this.nextCameraCallback++);
            this.cameraCallbacks.put(token, callback);
        }
        this.sendCamera(latitude, longitude, zoom, true, token);
    }

    private void sendCamera(double latitude, double longitude, float zoom, boolean animated, String token) {
        this.call("setCamera", latitude, longitude, zoom, animated, token);
    }

    @Override
    public void setOnMapClickListener(OnMapClickListener listener) {
        this.onMapClickListener = listener;
    }

    @Override
    public void setOnMarkerClickListener(OnMarkerClickListener listener) {
        this.onMarkerClickListener = listener;
    }

    @Override
    public void setPadding(int left, int top, int right, int bottom) {
        this.padding = new int[]{left, top, right, bottom};
        this.sendPadding();
        this.padFailedMessage();
    }

    private void sendPadding() {
        this.call("setPadding", this.padding[1] / this.density, this.padding[2] / this.density,
                this.padding[3] / this.density, this.padding[0] / this.density);
    }

    @Override
    public CameraPosition getCameraPosition() {
        return this.camera;
    }

    @Override
    public void setMyLocationButtonEnabled(boolean enabled) {
        // The page's own button is hidden with the rest of its controls; the app draws its own.
    }

    @Override
    public void setMyLocationEnabled(boolean enabled) {
        this.myLocationEnabled = enabled;
        if (!enabled) {
            this.myLocation = null;
        }
        this.updateLocationUpdates();
        this.sendMyLocation();
    }

    private void sendMyLocation() {
        if (this.myLocation == null) {
            this.call("setUser", null, null);
        } else {
            this.call("setUser", this.myLocation.getLatitude(), this.myLocation.getLongitude());
        }
    }

    private void updateLocationUpdates() {
        this.locationManager.removeUpdates(this);
        if (!this.myLocationEnabled || !this.resumed) {
            return;
        }
        final boolean fine = this.isGranted(ACCESS_FINE_LOCATION);
        if (!fine && !this.isGranted(ACCESS_COARSE_LOCATION)) {
            return;
        }
        for (final String provider : this.locationManager.getProviders(true)) {
            final boolean wanted = LocationManager.NETWORK_PROVIDER.equals(provider)
                    || (fine && LocationManager.GPS_PROVIDER.equals(provider));
            if (!wanted) {
                continue;
            }
            final Location last = this.locationManager.getLastKnownLocation(provider);
            if (last != null && (this.myLocation == null || last.getTime() > this.myLocation.getTime())) {
                this.onLocationChanged(last);
            }
            this.locationManager.requestLocationUpdates(
                    provider, LOCATION_INTERVAL_MS, LOCATION_DISTANCE_M, this, Looper.getMainLooper());
        }
    }

    private boolean isGranted(final String permission) {
        return ContextCompat.checkSelfPermission(this.activity, permission) == PERMISSION_GRANTED;
    }

    @Override
    public void onLocationChanged(@NonNull Location location) {
        this.myLocation = location;
        this.sendMyLocation();
    }

    // Abstract in LocationListener until API 30, so leaving these out crashes on older phones the
    // moment somebody switches location on or off.
    @Override
    public void onProviderEnabled(@NonNull String provider) {
    }

    @Override
    public void onProviderDisabled(@NonNull String provider) {
    }

    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {
    }

    @Override
    public void setRotateGesturesEnabled(boolean enabled) {
        this.rotateGesturesEnabled = enabled;
        this.call("setRotation", enabled);
    }

    @Override
    public void setCompassEnabled(boolean enabled) {
        this.compassEnabled = enabled;
        this.call("setCompass", enabled);
    }

    @Override
    public void setMapToolbarEnabled(boolean enabled) {
        // Google's directions / open-in-Maps shortcuts; the page has nothing like it.
    }

    @Override
    public void clear() {
        this.clearMarkers();
        this.clearPolylines();
    }

    @Override
    public View getMapView() {
        return this.webView;
    }

    // Start and stop rather than resume and pause: with a see-through window over the map, the map is
    // paused and still in view, and a page that is paused does not finish loading.
    @Override
    public void onStart(@NonNull LifecycleOwner owner) {
        if (this.webView != null) {
            this.webView.onResume();
        }
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        if (this.webView != null) {
            this.webView.onPause();
        }
    }

    @Override
    public void onResume(@NonNull LifecycleOwner owner) {
        if (!this.settings.getUserSettings().getMapProvider().equals(this.chosenMap)) {
            // Another map was chosen on the history screen, which this one is underneath.
            this.activity.recreate();
            return;
        }
        this.resumed = true;
        if (this.webView != null && this.loadFailed) {
            this.loadFailed = false;
            this.webView.loadUrl(PAGE);
        }
        this.updateLocationUpdates();
    }

    @Override
    public void onPause(@NonNull LifecycleOwner owner) {
        this.resumed = false;
        this.locationManager.removeUpdates(this);
    }

    @Override
    public void onDestroy(@NonNull LifecycleOwner owner) {
        this.destroyed = true;
        this.main.removeCallbacksAndMessages(null);
        this.cameraCallbacks.clear();
        this.locationManager.removeUpdates(this);
        this.removeWebView();
    }

    private void removeWebView() {
        final WebView view = this.webView;
        this.webView = null;
        this.ready = false;
        if (view != null) {
            this.container.removeView(view);
            view.destroy();
        }
    }
}
