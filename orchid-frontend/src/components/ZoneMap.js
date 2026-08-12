import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { MapContainer, TileLayer, GeoJSON, WMSTileLayer, useMap, useMapEvents, Marker, Circle } from 'react-leaflet';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { getFeatureKey, formatTitreFromProps } from '../utils/featureUtils';
import { getGeoServerApiBase } from '../api/geoserverApi';

// ─── Coordinate parser ───────────────────────────────────────────────────────
/**
 * Parses a coordinate string in multiple formats:
 *  - DMS: 31°39'06.3"N 7°58'59.8"W
 *  - DMS compact: 31 39 06.3N 7 58 59.8W
 *  - Decimal: 31.6517, -7.9833  or  31.6517 -7.9833
 * Returns { lat, lng } in decimal degrees, or null if unparseable.
 */
function parseCoordinates(input) {
  if (!input || typeof input !== 'string') return null;
  const s = input.trim();

  // ── DMS pattern: optional Unicode degree + optional minutes/seconds ──────
  // Matches: 31°39'06.3"N  /  31° 39' 06.3" N  /  31 39 06.3 N  etc.
  const matchFull = s.match(
    /([0-9]+(?:[.,][0-9]*)?)\s*[°\s]\s*(?:([0-9]+(?:[.,][0-9]*)?)\s*['\u2019\s]\s*(?:([0-9]+(?:[.,][0-9]*)?)\s*["\u2033]?)?)?\s*([NSns])[,\s]+([0-9]+(?:[.,][0-9]*)?)\s*[°\s]\s*(?:([0-9]+(?:[.,][0-9]*)?)\s*['\u2019\s]\s*(?:([0-9]+(?:[.,][0-9]*)?)\s*["\u2033]?)?)?\s*([EWew])/i
  );

  if (matchFull) {
    const toDecimal = (deg, min, sec) =>
      parseFloat((deg || '0').replace(',', '.')) +
      parseFloat((min || '0').replace(',', '.')) / 60 +
      parseFloat((sec || '0').replace(',', '.')) / 3600;

    let lat = toDecimal(matchFull[1], matchFull[2], matchFull[3]);
    let lng = toDecimal(matchFull[5], matchFull[6], matchFull[7]);
    if (/[Ss]/i.test(matchFull[4])) lat = -lat;
    if (/[Ww]/i.test(matchFull[8])) lng = -lng;
    if (lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180) return { lat, lng };
  }

  // ── Decimal degrees: "31.6517, -7.9833" or "31.6517 -7.9833" ──────────
  const decMatch = s.match(/^(-?[0-9]+(?:[.,][0-9]+)?)\s*[,\s]\s*(-?[0-9]+(?:[.,][0-9]+)?)$/);
  if (decMatch) {
    const lat = parseFloat(decMatch[1].replace(',', '.'));
    const lng = parseFloat(decMatch[2].replace(',', '.'));
    if (!Number.isNaN(lat) && !Number.isNaN(lng) &&
        lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180) {
      return { lat, lng };
    }
  }

  return null;
}

const SELECT_COLOR = '#fbbf24';

export const LAYER_PALETTE = [
  { fill: '#e8915a', stroke: '#c4703a' },
  { fill: '#3b82f6', stroke: '#1d4ed8' },
  { fill: '#22c55e', stroke: '#15803d' },
  { fill: '#a855f7', stroke: '#7e22ce' },
  { fill: '#06b6d4', stroke: '#0e7490' },
  { fill: '#f97316', stroke: '#c2410c' },
  { fill: '#ec4899', stroke: '#be185d' },
  { fill: '#eab308', stroke: '#a16207' },
  { fill: '#14b8a6', stroke: '#0f766e' },
  { fill: '#6366f1', stroke: '#4338ca' },
];

function isPointGeometry(feature) {
  const type = feature?.geometry?.type;
  return type === 'Point' || type === 'MultiPoint';
}

function isFeatureSelected(feature, selectedKey) {
  if (!selectedKey || !feature) return false;
  return getFeatureKey(feature) === selectedKey;
}

// ─── FitBoundsOnce ────────────────────────────────────────────────────────────
/**
 * Manually gather every finite coordinate from all layers and build a real
 * bounding box — L.geoJSON().getBounds() silently fails when any feature has
 * a null or NaN coordinate, which is common in files converted from .shp/.tab.
 */
function collectFiniteCoords(coords, out) {
  if (!Array.isArray(coords)) return;
  if (typeof coords[0] === 'number') {
    const [lng, lat] = coords;
    if (Number.isFinite(lng) && Number.isFinite(lat)) {
      out.push([lat, lng]); // Leaflet uses [lat, lng]
    }
  } else {
    coords.forEach((c) => collectFiniteCoords(c, out));
  }
}

function safeGetBounds(layers) {
  const pts = [];
  layers.forEach((l) => {
    (l.data?.features || []).forEach((f) => {
      const geom = f?.geometry;
      if (!geom) return;
      if (geom.type === 'GeometryCollection') {
        (geom.geometries || []).forEach((g) => g?.coordinates && collectFiniteCoords(g.coordinates, pts));
      } else if (geom.coordinates) {
        collectFiniteCoords(geom.coordinates, pts);
      }
    });
  });
  if (!pts.length) return null;
  return L.latLngBounds(pts);
}

function FitBoundsOnce({ layers, enabled, onDone }) {
  const map = useMap();
  const doneRef = useRef(false);

  useEffect(() => {
    if (!enabled || doneRef.current) return;
    const bounds = safeGetBounds(layers);
    if (bounds && bounds.isValid()) {
      map.fitBounds(bounds, { padding: [40, 40], maxZoom: 18 });
      doneRef.current = true;
      onDone?.();
    }
  }, [layers, map, enabled, onDone]);

  return null;
}

// ─── FitBoundsCommand — imperative zoom triggered by App ─────────────────────
function FitBoundsCommand({ bbox }) {
  const map = useMap();
  const lastRef = useRef(null);

  useEffect(() => {
    if (!bbox || bbox === lastRef.current) return;
    lastRef.current = bbox;
    const { minLon, minLat, maxLon, maxLat } = bbox;
    if (minLon == null) return;
    const bounds = L.latLngBounds(
      [minLat - 0.0002, minLon - 0.0002],
      [maxLat + 0.0002, maxLon + 0.0002]
    );
    if (bounds.isValid()) map.fitBounds(bounds, { padding: [60, 60], maxZoom: 19 });
  }, [bbox, map]);

  return null;
}

// ─── Viewport reporter ────────────────────────────────────────────────────────
function MapViewportReporter({ onViewportChange }) {
  const map = useMap();
  const report = useCallback(() => {
    const bounds = map.getBounds();
    const size = map.getSize();
    onViewportChange({
      minLon: bounds.getWest(), minLat: bounds.getSouth(),
      maxLon: bounds.getEast(), maxLat: bounds.getNorth(),
      zoom: map.getZoom(),
      bounds: { west: bounds.getWest(), south: bounds.getSouth(), east: bounds.getEast(), north: bounds.getNorth() },
      size: { width: size.x, height: size.y },
    });
  }, [map, onViewportChange]);
  useMapEvents({ moveend: report, zoomend: report });
  useEffect(() => { report(); }, [report]);
  return null;
}

// ─── Plan map click ───────────────────────────────────────────────────────────
function PlanMapClickHandler({ enabled, layerName, onMapClick }) {
  useMapEvents({
    click: (event) => {
      if (!enabled || !layerName || !onMapClick) return;
      const map = event.target;
      const bounds = map.getBounds();
      const size = map.getSize();
      onMapClick({
        lat: event.latlng.lat, lng: event.latlng.lng,
        mapState: {
          bounds: { west: bounds.getWest(), south: bounds.getSouth(), east: bounds.getEast(), north: bounds.getNorth() },
          size: { width: size.x, height: size.y },
        },
      });
    },
  });
  return null;
}

// ─── Geolocation button + marker ─────────────────────────────────────────────
const USER_ICON = L.divIcon({
  className: '',
  html: `<div class="geo-marker-pulse"><div class="geo-marker-dot"></div></div>`,
  iconSize: [22, 22],
  iconAnchor: [11, 11],
});

function GeolocationControl({ onLocation }) {
  const map = useMap();
  const [state, setState] = useState('idle'); // idle | loading | active | error
  const [position, setPosition] = useState(null);
  const [accuracy, setAccuracy] = useState(null);
  const watchRef = useRef(null);

  const stop = useCallback(() => {
    if (watchRef.current != null) {
      navigator.geolocation.clearWatch(watchRef.current);
      watchRef.current = null;
    }
    setState('idle');
    setPosition(null);
    setAccuracy(null);
    onLocation?.(null);
  }, [onLocation]);

  const start = useCallback(() => {
    if (!navigator.geolocation) {
      setState('error');
      return;
    }
    setState('loading');
    watchRef.current = navigator.geolocation.watchPosition(
      (pos) => {
        const { latitude, longitude, accuracy: acc, altitude, speed, heading } = pos.coords;
        const loc = { lat: latitude, lng: longitude, accuracy: acc, altitude, speed, heading, timestamp: pos.timestamp };
        setPosition([latitude, longitude]);
        setAccuracy(acc);
        setState('active');
        map.setView([latitude, longitude], Math.max(map.getZoom(), 16), { animate: true });
        onLocation?.(loc);
      },
      () => setState('error'),
      { enableHighAccuracy: true, maximumAge: 5000, timeout: 15000 }
    );
  }, [map, onLocation]);

  // cleanup on unmount
  useEffect(() => () => { if (watchRef.current != null) navigator.geolocation.clearWatch(watchRef.current); }, []);

  const toggle = useCallback(() => {
    if (state === 'active' || state === 'loading') { stop(); } else { start(); }
  }, [state, start, stop]);

  return (
    <>
      {/* The map button */}
      <div className="geo-control-container leaflet-top leaflet-right">
        <div className="leaflet-control">
          <button
            type="button"
            className={`geo-locate-btn ${state}`}
            onClick={toggle}
            title={state === 'active' ? 'Arrêter la géolocalisation' : 'Ma position'}
          >
            {state === 'loading' ? (
              <span className="geo-spinner" />
            ) : (
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" width="18" height="18">
                <circle cx="12" cy="12" r="3" />
                <path d="M12 2v3M12 19v3M2 12h3M19 12h3" />
                <path d="M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z" strokeOpacity="0.3" fill="currentColor" />
              </svg>
            )}
          </button>
          {state === 'error' && (
            <div className="geo-error-tip">Géolocalisation indisponible</div>
          )}
        </div>
      </div>

      {/* Accuracy circle */}
      {position && accuracy && (
        <Circle
          center={position}
          radius={accuracy}
          pathOptions={{ color: '#3b82f6', fillColor: '#3b82f6', fillOpacity: 0.08, weight: 1.5, dashArray: '4 4' }}
        />
      )}

      {/* User dot */}
      {position && (
        <Marker position={position} icon={USER_ICON} zIndexOffset={1000} />
      )}
    </>
  );
}

// ─── Single GeoJSON layer renderer ───────────────────────────────────────────
function GeoLayer({ data, palette, selectedKeys, onFeatureClick, canvasRenderer, layerKey }) {
  const { fill, stroke } = palette;

  const style = useMemo(
    () => (feature) => {
      if (isPointGeometry(feature)) return {};
      const key = getFeatureKey(feature);
      const isSelected = selectedKeys?.has(key);
      return {
        renderer: canvasRenderer,
        color: isSelected ? SELECT_COLOR : stroke,
        weight: isSelected ? 3 : 1.2,
        fillColor: isSelected ? SELECT_COLOR : fill,
        fillOpacity: isSelected ? 0.75 : 0.48,
      };
    },
    [selectedKeys, fill, stroke, canvasRenderer]
  );

  const pointToLayer = useCallback(
    (feature, latlng) => {
      const key = getFeatureKey(feature);
      const isSelected = selectedKeys?.has(key);
      return L.circleMarker(latlng, {
        renderer: canvasRenderer,
        radius: isSelected ? 9 : 6,
        color: isSelected ? SELECT_COLOR : stroke,
        weight: isSelected ? 3 : 1.5,
        fillColor: isSelected ? SELECT_COLOR : fill,
        fillOpacity: 0.9,
      });
    },
    [selectedKeys, fill, stroke, canvasRenderer]
  );

  const onEachFeature = useCallback(
    (feature, layer) => {
      layer.on({
        click: (e) => { L.DomEvent.stopPropagation(e); onFeatureClick?.(feature, e.latlng, e.originalEvent); },
        mouseover: (e) => {
          if (e.target.setStyle && !isPointGeometry(feature)) e.target.setStyle({ weight: 2.5, fillOpacity: 0.65 });
          e.target.bringToFront?.();
        },
        mouseout: (e) => {
          const key = getFeatureKey(feature);
          if (!selectedKeys?.has(key)) {
            if (e.target.setStyle && !isPointGeometry(feature))
              e.target.setStyle({ weight: 1.2, fillOpacity: 0.48, color: stroke, fillColor: fill });
          }
        },
      });
      const p = feature.properties || {};
      const label = formatTitreFromProps(p) || p.mappe || p.code_zone || p.CODE_ZONE || p.Designation ||
        p.name || p.nom || p.commune || p.label || p.libelle ||
        (p.num != null ? String(p.num) : null) || p._layer;
      if (label) layer.bindTooltip(String(label), { sticky: true, direction: 'top', className: 'map-tooltip' });
    },
    [selectedKeys, fill, stroke, onFeatureClick]
  );

  if (!data?.features?.length) return null;

  // Pre-filter: Leaflet silently skips (or crashes on) features with
  // null geometry or invalid coordinates — make the filter explicit here.
  const safeFeatures = data.features.filter((f) => {
    if (!f?.geometry?.type) return false;
    return true; // geometry was already cleaned by handlePreview
  });

  if (!safeFeatures.length) return null;
  const safeData = { ...data, features: safeFeatures };

  return (
    <GeoJSON key={layerKey} data={safeData} style={style} pointToLayer={pointToLayer} onEachFeature={onEachFeature} />
  );
}

// ─── Coordinate search control ───────────────────────────────────────────────
const COORD_PIN_ICON = L.divIcon({
  className: '',
  html: `<div class="coord-pin-outer"><div class="coord-pin-inner"></div></div>`,
  iconSize: [28, 28],
  iconAnchor: [14, 14],
});

function CoordSearchControl() {
  const map = useMap();
  const [open, setOpen] = useState(false);
  const [value, setValue] = useState('');
  const [error, setError] = useState('');
  const [pinPos, setPinPos] = useState(null);
  const [pinFading, setPinFading] = useState(false);
  const inputRef = useRef(null);
  const pinTimerRef = useRef(null);

  // focus input when panel opens
  useEffect(() => {
    if (open && inputRef.current) inputRef.current.focus();
  }, [open]);

  // clear pin after 5 s with fade
  const schedulePin = useCallback((pos) => {
    setPinPos(pos);
    setPinFading(false);
    if (pinTimerRef.current) clearTimeout(pinTimerRef.current);
    pinTimerRef.current = setTimeout(() => {
      setPinFading(true);
      pinTimerRef.current = setTimeout(() => setPinPos(null), 700);
    }, 5000);
  }, []);

  useEffect(() => () => { if (pinTimerRef.current) clearTimeout(pinTimerRef.current); }, []);

  const handleSubmit = useCallback((e) => {
    e?.preventDefault();
    setError('');
    const result = parseCoordinates(value);
    if (!result) {
      setError('Format non reconnu. Ex : 31°39\'06.3"N 7°58\'59.8"W');
      return;
    }
    map.flyTo([result.lat, result.lng], Math.max(map.getZoom(), 16), { duration: 1.2 });
    schedulePin(result);
    setOpen(false);
    setValue('');
  }, [map, value, schedulePin]);

  // Prevent map click propagation when clicking inside the panel
  const stopProp = useCallback((e) => e.stopPropagation(), []);

  return (
    <>
      {/* Control button (top-right, below geo button) */}
      <div className="coord-search-container leaflet-top leaflet-right" onClick={stopProp} onMouseDown={stopProp}>
        <div className="leaflet-control">
          <button
            type="button"
            className={`coord-search-btn${open ? ' active' : ''}`}
            onClick={() => { setOpen((v) => !v); setError(''); }}
            title="Rechercher par coordonnées"
          >
            {/* Target / crosshair icon */}
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" width="18" height="18">
              <circle cx="12" cy="12" r="4" />
              <path d="M12 2v4M12 18v4M2 12h4M18 12h4" />
            </svg>
          </button>

          {open && (
            <div className="coord-search-panel">
              <div className="coord-search-title">Aller à une coordonnée</div>
              <form onSubmit={handleSubmit}>
                <input
                  ref={inputRef}
                  className="coord-search-input"
                  type="text"
                  value={value}
                  onChange={(e) => { setValue(e.target.value); setError(''); }}
                  placeholder={`31°39'06.3"N 7°58'59.8"W`}
                  spellCheck={false}
                  autoComplete="off"
                />
                <div className="coord-search-hint">
                  DMS · Décimal (lat, lng)
                </div>
                {error && <div className="coord-search-error">{error}</div>}
                <button type="submit" className="coord-search-go">Aller →</button>
              </form>
            </div>
          )}
        </div>
      </div>

      {/* Temporary pin marker */}
      {pinPos && (
        <Marker
          position={[pinPos.lat, pinPos.lng]}
          icon={COORD_PIN_ICON}
          zIndexOffset={2000}
          opacity={pinFading ? 0 : 1}
        />
      )}
    </>
  );
}

// ─── Map Style Switcher (Satellite vs Standard) ──────────────────────────────
function MapStyleControl({ mapStyle, onStyleChange }) {
  const isSatellite = mapStyle === 'satellite';
  const stopProp = useCallback((e) => e.stopPropagation(), []);

  return (
    <div className="map-style-container leaflet-top leaflet-right" onClick={stopProp} onMouseDown={stopProp}>
      <div className="leaflet-control">
        <button
          type="button"
          className={`map-style-btn${isSatellite ? ' satellite' : ''}`}
          onClick={() => onStyleChange(isSatellite ? 'standard' : 'satellite')}
          title={isSatellite ? 'Passer en vue Carte classique' : 'Passer en vue Satellite HD'}
        >
          {isSatellite ? (
            <>
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" width="18" height="18">
                <polygon points="1 6 1 22 8 18 16 22 23 18 23 2 16 6 8 2 1 6" />
                <line x1="8" y1="2" x2="8" y2="18" />
                <line x1="16" y1="6" x2="16" y2="22" />
              </svg>
              <span>Vue Carte</span>
            </>
          ) : (
            <>
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" width="18" height="18">
                <circle cx="12" cy="12" r="9" />
                <path d="M12 3a9 9 0 0 0 0 18" />
                <path d="M3.6 9h16.8M3.6 15h16.8" />
              </svg>
              <span>Vue Satellite</span>
            </>
          )}
        </button>
      </div>
    </div>
  );
}

// ─── Main ZoneMap ─────────────────────────────────────────────────────────────
function ZoneMap({
  layers = [],
  selectedKeys,
  onFeatureClick,
  onViewportChange,
  fitBoundsOnLoad,
  onInitialFit,
  wmsLayerName,
  planClickEnabled,
  onPlanMapClick,
  zoomToBbox,
  onUserLocation,
}) {
  const [mapStyle, setMapStyle] = useState('standard');
  const canvasRenderer = useMemo(() => L.canvas({ padding: 0.5 }), []);

  const layerKeys = useMemo(
    () => layers.map((l) => `${l.id}-${l.data?.features?.length || 0}`),
    [layers]
  );

  const visibleLayers = layers.filter((l) => l.data?.features?.length);

  return (
    <MapContainer
      center={[31.6255, -7.9811]}
      zoom={11}
      minZoom={4}
      maxZoom={20}
      style={{ height: '100%', width: '100%' }}
      zoomControl
      preferCanvas
    >
      {mapStyle === 'satellite' ? (
        <>
          <TileLayer
            attribution='&copy; <a href="https://www.esri.com/">Esri World Imagery</a>'
            url="https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
            maxZoom={19}
          />
          <TileLayer
            attribution=""
            url="https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Transportation/MapServer/tile/{z}/{y}/{x}"
            maxZoom={19}
            opacity={0.8}
          />
        </>
      ) : (
        <TileLayer
          attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>'
          url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
          maxZoom={20}
        />
      )}
      {wmsLayerName && (
        <WMSTileLayer
          url={`${getGeoServerApiBase()}/api/geoserver/wms`}
          params={{ service: 'WMS', version: '1.1.1', request: 'GetMap', layers: wmsLayerName, format: 'image/png', transparent: true, styles: '' }}
          transparent
          opacity={planClickEnabled ? 0.85 : 0.7}
        />
      )}
      {onViewportChange && <MapViewportReporter onViewportChange={onViewportChange} />}
      {planClickEnabled && (
        <PlanMapClickHandler enabled={planClickEnabled} layerName={wmsLayerName} onMapClick={onPlanMapClick} />
      )}
      {layers.map((layer, idx) => (
        layer.data ? (
          <GeoLayer
            key={layerKeys[idx]}
            layerKey={layerKeys[idx]}
            data={layer.data}
            palette={layer.palette}
            selectedKeys={selectedKeys}
            onFeatureClick={onFeatureClick}
            canvasRenderer={canvasRenderer}
          />
        ) : null
      ))}
      <FitBoundsOnce layers={visibleLayers} enabled={fitBoundsOnLoad} onDone={onInitialFit} />
      <FitBoundsCommand bbox={zoomToBbox} />
      <MapStyleControl mapStyle={mapStyle} onStyleChange={setMapStyle} />
      <GeolocationControl onLocation={onUserLocation} />
      <CoordSearchControl />
    </MapContainer>
  );
}

export default ZoneMap;
