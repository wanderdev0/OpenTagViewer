package dev.wander.android.opentagviewer.ui.maps;

import static android.Manifest.permission.ACCESS_COARSE_LOCATION;
import static android.Manifest.permission.ACCESS_FINE_LOCATION;
import static android.content.pm.PackageManager.PERMISSION_GRANTED;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.PointF;
import android.graphics.RectF;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import org.maplibre.android.BuildConfig;
import org.maplibre.android.MapLibre;
import org.maplibre.android.camera.CameraUpdate;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.location.LocationComponent;
import org.maplibre.android.location.LocationComponentActivationOptions;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.Style;
import org.maplibre.android.maps.UiSettings;
import org.maplibre.android.style.expressions.Expression;
import org.maplibre.android.style.layers.LineLayer;
import org.maplibre.android.style.layers.Property;
import org.maplibre.android.style.layers.PropertyFactory;
import org.maplibre.android.style.layers.SymbolLayer;
import org.maplibre.android.style.sources.GeoJsonSource;
import org.maplibre.geojson.Feature;
import org.maplibre.geojson.FeatureCollection;
import org.maplibre.geojson.LineString;
import org.maplibre.geojson.Point;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * OpenStreetMap data drawn by MapLibre, in colours that look like iOS Maps, light and dark.
 *
 * <p>No API key and no account. The two styles are {@code assets/maplibre/cupertino-*.json}, from
 * <a href="https://github.com/humanlike-co/humanlike-maps">Humanlike Maps</a> (MIT, see NOTICE).
 * The tiles and letters come from <a href="https://openfreemap.org">OpenFreeMap</a>, which asks for
 * neither a key nor a limit. Any other server with OpenMapTiles data works by changing the address
 * in those two files.
 *
 * <p><b>Pins and lines are layers of the style, so a new style has none.</b> Changing between light
 * and dark loads a style, which takes everything added to the old one with it. What should be on
 * the map is therefore kept here, and {@link #onStyleLoaded} puts it back.
 *
 * <p><b>Zoom is one less than Google's for the same view</b>, because MapLibre counts in tiles of
 * 512 where Google counts in tiles of 256. {@link #ZOOM_OFFSET} converts on the way in and out, so
 * a camera position saved with one provider opens the same view with another.
 *
 * <p><b>It draws with native code on a thread of its own</b>, where a crash takes the app with it.
 * {@link #startGuard} records each start until the first frame is there, and
 * {@link MapProviderFactory#effectiveProvider} opens another map when the last start never got
 * that far.
 */
public class MapLibreMapProvider implements IMapProvider, DefaultLifecycleObserver {
    private static final String TAG = MapLibreMapProvider.class.getSimpleName();

    private static final String STYLE_LIGHT = "maplibre/cupertino-light.json";
    private static final String STYLE_DARK = "maplibre/cupertino-dark.json";

    private static final float ZOOM_OFFSET = 1f;

    private static final String MARKERS = "otv-markers";
    private static final String LINES = "otv-lines";
    private static final String DOTTED_LINES = "otv-dotted-lines";

    private static final String ID = "id";
    private static final String ICON = "icon";
    private static final String ALPHA = "alpha";
    private static final String Z_INDEX = "z";
    private static final String COLOR = "color";
    private static final String WIDTH = "width";
    private static final String DOTTED = "dotted";

    private static final String PREFERENCES = "map_start";
    private static final String KEY_STARTING = "starting";
    private static final String THIS_PROCESS = UUID.randomUUID().toString();

    private static final int DEFAULT_PIN_COLOR = 0xFFEA4335;
    private static final int TAP_SLOP_DP = 6;
    private static final int ATTRIBUTION_MARGIN_DP = 4;

    private final Map<String, MapMarker> markers = new LinkedHashMap<>();
    private final Map<String, Float> markerZIndices = new HashMap<>();
    private final Map<String, MapPolyline> polylines = new LinkedHashMap<>();

    private Activity activity;
    private ViewGroup container;
    private MapView mapView;
    private MapLibreMap map;
    private Style style;
    private String requestedStyle;
    private float density = 1;
    private MapStartGuard startGuard;
    private boolean drawn = false;

    private MapStyle mapStyle = MapStyle.FOLLOW_SYSTEM;
    private boolean myLocationEnabled = false;

    private OnMapClickListener onMapClickListener;
    private OnMarkerClickListener onMarkerClickListener;

    @Override
    public void initialize(Activity activity, int containerViewId, OnMapReadyCallback callback) {
        this.activity = activity;
        this.density = activity.getResources().getDisplayMetrics().density;
        this.container = activity.findViewById(containerViewId);
        if (this.container == null) {
            Log.e(TAG, "Container view not found for id: " + containerViewId);
            return;
        }

        this.startGuard = startGuard(activity);
        this.startGuard.started();

        // Has to come before the first MapView.
        MapLibre.getInstance(activity);
        this.mapView = new MapView(activity);
        this.mapView.onCreate(null);
        this.container.addView(this.mapView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Not before there is a style: until then a frame is empty and has tried next to nothing.
        this.mapView.addOnDidFinishRenderingFrameListener((fully, encodingTime, renderingTime) -> {
            if (!this.drawn && this.style != null) {
                this.drawn = true;
                this.startGuard.finished();
            }
        });

        this.mapView.getMapAsync(readyMap -> {
            this.map = readyMap;
            readyMap.addOnMapClickListener(this::onMapTapped);

            // The logo is optional; naming where the map comes from is not, and that is the "i".
            final UiSettings ui = readyMap.getUiSettings();
            ui.setLogoEnabled(false);
            this.placeAttribution(0, 0);
            // This app shows flat maps on every provider.
            ui.setTiltGesturesEnabled(false);

            this.loadStyle();
            if (callback != null) {
                callback.onMapReady(this);
            }
        });

        // Not the onResume/onPause/onDestroy of IMapProvider: MapLibre also needs start and stop,
        // and the history screen makes those calls for AMap alone. An observer added late is told
        // of everything it missed, so the view cannot be left behind.
        if (activity instanceof LifecycleOwner) {
            ((LifecycleOwner) activity).getLifecycle().addObserver(this);
        }
    }

    /**
     * The record of this map being started. {@code commit()}, never {@code apply()}: the process may
     * be about to die, and what {@code apply()} has not written yet dies with it.
     */
    static MapStartGuard startGuard(final Context context) {
        return startGuard(context, THIS_PROCESS);
    }

    @VisibleForTesting
    static MapStartGuard startGuard(final Context context, final String process) {
        final SharedPreferences preferences =
                context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
        final MapStartGuard.Store store = new MapStartGuard.Store() {
            @Override
            public String get() {
                return preferences.getString(KEY_STARTING, null);
            }

            @Override
            public void set(final String attempt) {
                if (!preferences.edit().putString(KEY_STARTING, attempt).commit()) {
                    Log.w(TAG, "Could not record that the map is starting; a crash would go unnoticed");
                }
            }

            @Override
            public void clear() {
                preferences.edit().remove(KEY_STARTING).commit();
            }
        };
        return new MapStartGuard(store, MapStartGuard.attemptFor(MapProviderFactory.PROVIDER_MAPLIBRE,
                dev.wander.android.opentagviewer.BuildConfig.VERSION_CODE,
                BuildConfig.MAPLIBRE_VERSION_STRING), process);
    }

    @Override
    public void setMapStyle(MapStyle mapStyle) {
        this.mapStyle = mapStyle == null ? MapStyle.FOLLOW_SYSTEM : mapStyle;
        this.loadStyle();
    }

    private void loadStyle() {
        if (this.map == null) {
            return;
        }
        final int night = this.activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        final boolean dark = this.mapStyle == MapStyle.DARK
                || (this.mapStyle == MapStyle.FOLLOW_SYSTEM && night == Configuration.UI_MODE_NIGHT_YES);
        final String asset = dark ? STYLE_DARK : STYLE_LIGHT;
        // The screens set the style on every resume, and loading one empties the map for a moment.
        if (asset.equals(this.requestedStyle)) {
            return;
        }
        try {
            // The styles name places in English first. The phone's language goes there instead, and
            // a place without a name in it falls back the way the style already does.
            final String language = this.activity.getResources().getConfiguration()
                    .getLocales().get(0).getLanguage();
            final String json = this.readAsset(asset).replace("name:en", "name:" + language);
            this.requestedStyle = asset;
            this.style = null;
            this.map.setStyle(new Style.Builder().fromJson(json), this::onStyleLoaded);
        } catch (final IOException e) {
            Log.e(TAG, "Could not read the map style " + asset, e);
        }
    }

    private String readAsset(final String name) throws IOException {
        try (InputStream in = this.activity.getAssets().open(name)) {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                out.write(buffer, 0, count);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void onStyleLoaded(final Style loaded) {
        this.style = loaded;

        loaded.addSource(new GeoJsonSource(LINES));
        loaded.addLayer(lineLayer(LINES).withFilter(
                Expression.eq(Expression.get(DOTTED), Expression.literal(false))));
        // A dash pattern is the one line property that cannot differ per line within a layer.
        loaded.addLayer(lineLayer(DOTTED_LINES)
                .withFilter(Expression.eq(Expression.get(DOTTED), Expression.literal(true)))
                .withProperties(PropertyFactory.lineDasharray(new Float[]{1f, 1f})));

        loaded.addSource(new GeoJsonSource(MARKERS));
        loaded.addLayer(new SymbolLayer(MARKERS, MARKERS).withProperties(
                PropertyFactory.iconImage(Expression.get(ICON)),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconOpacity(Expression.get(ALPHA)),
                PropertyFactory.symbolSortKey(Expression.get(Z_INDEX)),
                // Otherwise a pin near another one, or near a street name, is left out.
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true)));

        this.markers.values().forEach(this::addIcon);
        this.drawPolylines();
        this.drawMarkers();
        this.showMyLocation();
    }

    private static LineLayer lineLayer(final String id) {
        return new LineLayer(id, LINES).withProperties(
                PropertyFactory.lineColor(Expression.toColor(Expression.get(COLOR))),
                PropertyFactory.lineWidth(Expression.get(WIDTH)),
                PropertyFactory.lineOpacity(Expression.get(ALPHA)),
                PropertyFactory.lineSortKey(Expression.get(Z_INDEX)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND));
    }

    @Override
    public String addMarker(MapMarker marker) {
        this.markers.put(marker.getId(), marker);
        this.markerZIndices.put(marker.getId(), marker.getZIndex());
        this.addIcon(marker);
        this.drawMarkers();
        return marker.getId();
    }

    private void addIcon(final MapMarker marker) {
        if (this.style != null) {
            this.style.addImage(iconName(marker.getId()), this.iconOf(marker));
        }
    }

    private static String iconName(final String markerId) {
        return MARKERS + "/" + markerId;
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

    private void drawMarkers() {
        final List<Feature> features = new ArrayList<>();
        for (final MapMarker marker : this.markers.values()) {
            if (!marker.isVisible()) {
                continue;
            }
            final Feature feature = Feature.fromGeometry(
                    Point.fromLngLat(marker.getLongitude(), marker.getLatitude()));
            feature.addStringProperty(ID, marker.getId());
            feature.addStringProperty(ICON, iconName(marker.getId()));
            feature.addNumberProperty(ALPHA, marker.getAlpha());
            feature.addNumberProperty(Z_INDEX, this.markerZIndices.getOrDefault(marker.getId(), 0f));
            features.add(feature);
        }
        this.show(MARKERS, features);
    }

    private void show(final String sourceId, final List<Feature> features) {
        if (this.style == null) {
            return;
        }
        final GeoJsonSource source = this.style.getSourceAs(sourceId);
        if (source != null) {
            source.setGeoJson(FeatureCollection.fromFeatures(features));
        }
    }

    @Override
    public void removeMarker(String markerId) {
        if (this.markers.remove(markerId) == null) {
            return;
        }
        this.markerZIndices.remove(markerId);
        this.drawMarkers();
        if (this.style != null) {
            this.style.removeImage(iconName(markerId));
        }
    }

    @Override
    public void setMarkerZIndex(String markerId, float zIndex) {
        if (!this.markers.containsKey(markerId)) {
            Log.d(TAG, "No marker to re-order for markerId=" + markerId);
            return;
        }
        this.markerZIndices.put(markerId, zIndex);
        this.drawMarkers();
    }

    @Override
    public void clearMarkers() {
        final List<String> ids = new ArrayList<>(this.markers.keySet());
        this.markers.clear();
        this.markerZIndices.clear();
        this.drawMarkers();
        if (this.style != null) {
            ids.forEach(id -> this.style.removeImage(iconName(id)));
        }
    }

    @Override
    public String addPolyline(MapPolyline polyline) {
        this.polylines.put(polyline.getId(), polyline);
        this.drawPolylines();
        return polyline.getId();
    }

    private void drawPolylines() {
        final List<MapPolyline> ordered = new ArrayList<>(this.polylines.values());
        ordered.sort(Comparator.comparingDouble(MapPolyline::getZIndex));
        final List<Feature> features = new ArrayList<>();
        for (final MapPolyline line : ordered) {
            if (!line.isVisible()) {
                continue;
            }
            final List<Point> points = line.getPoints().stream()
                    .map(point -> Point.fromLngLat(point.getLongitude(), point.getLatitude()))
                    .collect(Collectors.toList());
            final Feature feature = Feature.fromGeometry(LineString.fromLngLats(points));
            feature.addStringProperty(COLOR, PropertyFactory.lineColor(line.getColor()).getValue());
            // Pixels to the app, dp to MapLibre.
            feature.addNumberProperty(WIDTH, line.getWidth() / this.density);
            feature.addNumberProperty(ALPHA, line.getAlpha());
            // Its place in the order, not its z-index: MapLibre draws lines that share a number last
            // one first, which would put the history line underneath its own outline.
            feature.addNumberProperty(Z_INDEX, features.size());
            feature.addBooleanProperty(DOTTED, line.isDotted());
            features.add(feature);
        }
        this.show(LINES, features);
    }

    @Override
    public void removePolyline(String polylineId) {
        if (this.polylines.remove(polylineId) != null) {
            this.drawPolylines();
        }
    }

    @Override
    public void clearPolylines() {
        this.polylines.clear();
        this.drawPolylines();
    }

    @Override
    public void moveCamera(double latitude, double longitude, float zoom) {
        if (this.map != null) {
            this.map.moveCamera(cameraAt(latitude, longitude, zoom));
        }
    }

    @Override
    public void animateCamera(double latitude, double longitude, float zoom, Runnable callback) {
        if (this.map == null) {
            return;
        }
        this.map.animateCamera(cameraAt(latitude, longitude, zoom), new MapLibreMap.CancelableCallback() {
            @Override
            public void onFinish() {
                if (callback != null) {
                    callback.run();
                }
            }

            // Callers undo something here - the history screen its padding - so a finger that stops
            // the movement has to count as its end.
            @Override
            public void onCancel() {
                this.onFinish();
            }
        });
    }

    private static CameraUpdate cameraAt(double latitude, double longitude, float zoom) {
        return CameraUpdateFactory.newLatLngZoom(new LatLng(latitude, longitude), zoom - ZOOM_OFFSET);
    }

    @Override
    public void setOnMapClickListener(OnMapClickListener listener) {
        this.onMapClickListener = listener;
    }

    @Override
    public void setOnMarkerClickListener(OnMarkerClickListener listener) {
        this.onMarkerClickListener = listener;
    }

    private boolean onMapTapped(final LatLng point) {
        final PointF at = this.map.getProjection().toScreenLocation(point);
        final float slop = TAP_SLOP_DP * this.density;
        final RectF around = new RectF(at.x - slop, at.y - slop, at.x + slop, at.y + slop);

        String tapped = null;
        float highest = Float.NEGATIVE_INFINITY;
        for (final Feature feature : this.map.queryRenderedFeatures(around, MARKERS)) {
            final String id = feature.getStringProperty(ID);
            final float zIndex = this.markerZIndices.getOrDefault(id, 0f);
            if (zIndex > highest) {
                tapped = id;
                highest = zIndex;
            }
        }
        if (tapped != null && this.onMarkerClickListener != null) {
            this.onMarkerClickListener.onMarkerClick(tapped);
            return true;
        }
        if (this.onMapClickListener != null) {
            this.onMapClickListener.onMapClick(point.getLatitude(), point.getLongitude());
            return true;
        }
        return false;
    }

    @Override
    public void setPadding(int left, int top, int right, int bottom) {
        if (this.map != null) {
            this.map.setPadding(left, top, right, bottom);
            this.placeAttribution(left, bottom);
        }
    }

    private void placeAttribution(final int left, final int bottom) {
        final int margin = Math.round(ATTRIBUTION_MARGIN_DP * this.density);
        this.map.getUiSettings().setAttributionMargins(left + margin, 0, 0, bottom + margin);
    }

    @Override
    public CameraPosition getCameraPosition() {
        if (this.map == null) {
            return null;
        }
        final org.maplibre.android.camera.CameraPosition position = this.map.getCameraPosition();
        if (position.target == null) {
            return null;
        }
        return new CameraPosition(position.target.getLatitude(), position.target.getLongitude(),
                (float) position.zoom + ZOOM_OFFSET);
    }

    @Override
    public void setMyLocationButtonEnabled(boolean enabled) {
        // MapLibre has no such button; the app draws its own.
    }

    @Override
    public void setMyLocationEnabled(boolean enabled) {
        this.myLocationEnabled = enabled;
        this.showMyLocation();
    }

    // Lint cannot follow the permission check into a helper.
    @SuppressLint("MissingPermission")
    private void showMyLocation() {
        if (this.map == null || this.style == null) {
            return;
        }
        final boolean allowed = this.isGranted(ACCESS_FINE_LOCATION) || this.isGranted(ACCESS_COARSE_LOCATION);
        final LocationComponent location = this.map.getLocationComponent();
        if (this.myLocationEnabled && allowed) {
            if (!location.isLocationComponentActivated()) {
                location.activateLocationComponent(LocationComponentActivationOptions
                        .builder(this.activity, this.style).build());
            }
            location.setLocationComponentEnabled(true);
        } else if (location.isLocationComponentActivated()) {
            location.setLocationComponentEnabled(false);
        }
    }

    private boolean isGranted(final String permission) {
        return ContextCompat.checkSelfPermission(this.activity, permission) == PERMISSION_GRANTED;
    }

    @Override
    public void setRotateGesturesEnabled(boolean enabled) {
        if (this.map != null) {
            this.map.getUiSettings().setRotateGesturesEnabled(enabled);
        }
    }

    @Override
    public void setCompassEnabled(boolean enabled) {
        if (this.map != null) {
            this.map.getUiSettings().setCompassEnabled(enabled);
        }
    }

    @Override
    public void setMapToolbarEnabled(boolean enabled) {
        // Google's directions / open-in-Maps shortcuts; MapLibre has nothing like it.
    }

    @Override
    public void clear() {
        this.clearMarkers();
        this.clearPolylines();
    }

    @Override
    public View getMapView() {
        return this.mapView;
    }

    @Override
    public void onStart(@NonNull LifecycleOwner owner) {
        // Left and come back to before it had drawn, so it is still starting.
        if (!this.drawn) {
            this.startGuard.started();
        }
        this.mapView.onStart();
    }

    @Override
    public void onResume(@NonNull LifecycleOwner owner) {
        this.mapView.onResume();
    }

    @Override
    public void onPause(@NonNull LifecycleOwner owner) {
        this.mapView.onPause();
    }

    @Override
    public void onStop(@NonNull LifecycleOwner owner) {
        // Closing the app while the map loads is not a crash. Not already on pause: with a dialog or
        // a see-through window over it the map is paused, still in view, and still starting.
        this.startGuard.finished();
        this.mapView.onStop();
    }

    @Override
    public void onDestroy(@NonNull LifecycleOwner owner) {
        this.startGuard.finished();
        this.map = null;
        this.style = null;
        this.container.removeView(this.mapView);
        this.mapView.onDestroy();
    }
}
