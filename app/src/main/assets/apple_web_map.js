/*
 * Drives the map that https://maps.apple.com/ has already drawn. AppleWebMapProvider injects this
 * once the page has loaded and then calls window.otvMap; results come back through OtvMapBridge.
 *
 * Pins and lines are MapKit's own ImageAnnotation and PolylineOverlay. MapKit draws both in the map's
 * own frame, so they move with it exactly, and it keeps pins above lines. Page elements moved to
 * follow the map would arrive after it and visibly trail it during a drag.
 */
(() => {
  'use strict';
  if (window.otvMap) { window.OtvMapBridge?.onReady(); return; }

  const TILE = 256;
  const TAP_SLOP = 6;
  const USER = 'otv-user';
  const pins = new Map();
  const lines = new Map();
  let map = null;
  let moveTo = null;
  let dark = false;
  let pendingCamera = null;
  let padding = { top: 0, right: 0, bottom: 0, left: 0 };

  const style = document.createElement('style');
  document.head.appendChild(style);
  // The page's own search, buttons and place cards go. Its legal links stay: the page makes them
  // transparent while its own card is up, and here they belong in sight, above the app's tag cards.
  function restyle() {
    style.textContent = `
      #shell-navigation, #shell-tray, look-around-view-element,
      #shell-map-controls #ttr-control-container, #shell-map-controls .mw-zoom-controls,
      #shell-map-controls .mw-look-around, #shell-map-controls .mw-top-right-controls-container
        { display: none !important }
      #shell-map-controls .mw-legal-links
        { position: fixed !important; right: 8px; bottom: ${padding.bottom + 4}px; z-index: 1;
          opacity: 1 !important }
      #shell-map-controls .mw-legal-links, #shell-map-controls .mw-legal-links *
        { color: ${dark ? '#ccc' : '#666'} !important; pointer-events: auto !important }`;
  }
  restyle();

  const coordinate = (lat, lon) => new mapkit.Coordinate(lat, lon);
  const width = () => map.element.clientWidth - padding.left - padding.right;

  // MapKit puts the pin added last on top, so a pin goes in again to come up, followed by those that
  // belong above it.
  function stack(pin) {
    [pin, ...[...pins.values()].filter(other => other.z > pin.z).sort((a, b) => a.z - b.z)].forEach(each => {
      map.removeAnnotation(each.annotation);
      map.addAnnotation(each.annotation);
    });
  }
  function forget(id) {
    const pin = pins.get(id);
    if (pin) map.removeAnnotation(pin.annotation);
    pins.delete(id);
  }
  // MapKit puts the middle of the picture's bottom edge on the point, which is a pin's own point.
  function show(pin, options) {
    forget(pin.id);
    const annotation = new mapkit.ImageAnnotation(coordinate(pin.lat, pin.lon), {
      url: { 1: pin.icon }, size: { width: pin.width, height: pin.height }, visible: pin.visible,
      // Required, or MapKit leaves out a pin that is close to another one. Taps go through onTap.
      displayPriority: 1000, enabled: false, calloutEnabled: false, animates: false, ...options,
    });
    const kept = { ...pin, annotation };
    pins.set(pin.id, kept);
    stack(kept);
  }
  // The location dot: blue, with a white ring and a soft edge, 24 wide.
  function drawDot() {
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 96;
    const pen = canvas.getContext('2d');
    [['rgba(0,0,0,.18)', 46], ['#fff', 42], ['#0a84ff', 30]].forEach(([color, radius]) => {
      pen.fillStyle = color;
      pen.beginPath();
      pen.arc(48, 48, radius, 0, 2 * Math.PI);
      pen.fill();
    });
    return canvas.toDataURL();
  }

  function onTap(x, y) {
    const hit = [...pins.values()].filter(pin => {
      if (pin.id === USER || !pin.visible) return false;
      const at = map.convertCoordinateToPointOnPage(coordinate(pin.lat, pin.lon));
      return Math.abs(x - at.x) <= pin.width / 2 + TAP_SLOP
        && y >= at.y - pin.height - TAP_SLOP && y <= at.y + TAP_SLOP;
    }).sort((a, b) => b.z - a.z)[0];
    if (hit) { window.OtvMapBridge?.onPinTap(hit.id); return; }
    const at = map.convertPointOnPageToCoordinate(new DOMPoint(x, y));
    if (at) window.OtvMapBridge?.onMapTap(at.latitude, at.longitude);
  }

  // The same number means the same view as on Google Maps: a world of 256 * 2^zoom dp.
  function report() {
    const zoom = Math.log2(360 * width() / (TILE * map.region.span.longitudeDelta));
    window.OtvMapBridge?.onCamera(map.center.latitude, map.center.longitude, zoom);
  }
  function cameraDone() {
    if (!pendingCamera) return;
    clearTimeout(pendingCamera.timer);
    const token = pendingCamera.token;
    pendingCamera = null;
    window.OtvMapBridge?.onCameraDone(token);
  }

  window.otvMap = {
    setPin(pin) { show(pin); },
    removePin(id) { forget(id); },
    setPinZ(id, z) {
      const pin = pins.get(id);
      if (pin) { pin.z = z; stack(pin); }
    },
    setLine(line) {
      this.removeLine(line.id);
      const overlay = new mapkit.PolylineOverlay(line.points.map(p => coordinate(p[0], p[1])), {
        enabled: false,
        style: new mapkit.Style({
          strokeColor: line.color, strokeOpacity: line.alpha, lineWidth: line.width,
          lineCap: 'round', lineJoin: 'round', lineDash: line.dash || [],
        }),
      });
      lines.set(line.id, overlay);
      map.addOverlay(overlay);
    },
    removeLine(id) {
      const line = lines.get(id);
      if (line) map.removeOverlay(line);
      lines.delete(id);
    },
    setCamera(lat, lon, zoom, animated, token) {
      cameraDone();
      const span = 360 * width() / (TILE * 2 ** zoom);
      // A region is fitted, so a sliver of latitude leaves the width to decide the zoom.
      moveTo(new mapkit.CoordinateRegion(coordinate(lat, lon),
        new mapkit.CoordinateSpan(span / 1000, span)), animated);
      // Moving to where the map already is sends no region-change-end.
      if (token) pendingCamera = { token, timer: setTimeout(cameraDone, 1500) };
      if (!animated) report();
    },
    setUser(lat, lon) {
      if (lat === null) { this.removePin(USER); return; }
      show({ id: USER, lat, lon, icon: drawDot(), width: 24, height: 24, z: -1, visible: true },
        { anchorOffset: new DOMPoint(0, -12) });
    },
    setPadding(top, right, bottom, left) {
      padding = { top, right, bottom, left };
      map.padding = new mapkit.Padding(top, right, bottom, left);
      restyle();
    },
    setDark(on) {
      dark = on;
      map.colorScheme = on ? 'dark' : 'light';
      restyle();
    },
    setRotation(enabled) { map.isRotationEnabled = enabled; },
    setCompass(enabled) {
      map.showsCompass = mapkit.FeatureVisibility[enabled ? 'Adaptive' : 'Hidden'];
    },
  };

  let attempts = 0;
  (function install() {
    map = window.mapkit?.maps?.[0];
    if (!map) {
      if (++attempts < 900) requestAnimationFrame(install);
      else window.OtvMapBridge?.onFailed('maps.apple.com did not create a map');
      return;
    }
    // The page keeps setting room for its own card, which moves the centre the app saves and
    // restores. It does so through setPadding; this script uses the property.
    map.setPadding = () => {};
    // Once started, it also takes every pin off the map, whoever added them, or moves to fit the
    // pins it finds. The camera and the pins are the app's here.
    moveTo = map.setRegionAnimated.bind(map);
    ['removeAnnotations', 'showItems', 'setRegionAnimated', 'setCenterAnimated']
      .forEach(name => { map[name] = () => {}; });
    window.otvMap.setPadding(0, 0, 0, 0);
    // Apple's places would open Apple's card, which this app has no room for.
    map.selectableMapFeatures = [];
    map.addEventListener('region-change-end', () => {
      report();
      cameraDone();
    });
    map.addEventListener('single-tap', event => onTap(event.pointOnPage.x, event.pointOnPage.y));
    window.OtvMapBridge?.onReady();
  })();
})();
