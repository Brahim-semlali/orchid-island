import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import './App.css';
import FilterSidebar from './components/FilterSidebar';
import FeatureDetailPanel from './components/FeatureDetailPanel';
import ZoneMap, { LAYER_PALETTE } from './components/ZoneMap';
import {
  fetchTitreSecteurs,
  fetchTitreStats,
  fetchTitresGeoJson,
  importTitres,
} from './api/titreApi';
import { fetchPostgisGeoJson, fetchPostgisTables } from './api/postgisApi';
import {
  connectDatabase,
  disconnectDatabase,
  fetchDatabaseGeoJson,
} from './api/databaseApi';
import { fetchPlanAmenagementGeoJson, getGeoServerLayerName, identifyPlanFeatureAtPoint } from './api/geoserverApi';
import { previewGisFile } from './api/gisApi';
import { getFeatureKey, getFeatureArea } from './utils/featureUtils';

const DATA_MODES = {
  NONE: 'none',
  TITRES: 'titres',
  POSTGIS: 'postgis',
  EXTERNAL: 'external',
  PREVIEW: 'preview',
  GEOSERVER: 'geoserver',
};

/**
 * GeoJSON files exported by QGIS / ArcGIS / ogr2ogr can contain bare NaN /
 * Infinity tokens both in properties AND in coordinate arrays. Replace all
 * occurrences with null so JSON.parse() does not throw.
 */
function sanitizeGeoJsonText(text) {
  // Replace ALL occurrences of bare NaN, Infinity, -Infinity anywhere in JSON
  // (in values, arrays, objects) — not just after specific delimiters.
  return text
    .replace(/:\s*NaN\b/g, ': null')
    .replace(/:\s*-?Infinity\b/g, ': null')
    .replace(/,\s*NaN\b/g, ', null')
    .replace(/,\s*-?Infinity\b/g, ', null')
    .replace(/\[\s*NaN\b/g, '[null')
    .replace(/\[\s*-?Infinity\b/g, '[null')
    .replace(/\bNaN(?=\s*[,\]\}])/g, 'null')
    .replace(/\b-?Infinity(?=\s*[,\]\}])/g, 'null');
}

/**
 * Recursively cleans coordinate arrays in a GeoJSON geometry:
 *  - replaces null / NaN / Infinity values with 0 so Leaflet won't crash
 *  - drops degenerate rings (< 3 positions for LinearRing)
 * Returns null when the geometry is completely unrenderable.
 */
function cleanCoordValue(v) {
  if (v == null || (typeof v === 'number' && !Number.isFinite(v))) return 0;
  return v;
}

function cleanRing(ring) {
  if (!Array.isArray(ring)) return [];
  return ring
    .filter((pt) => Array.isArray(pt) && pt.length >= 2)
    .map((pt) => pt.map(cleanCoordValue));
}

function cleanGeometryCoords(geom) {
  if (!geom || !geom.type) return null;
  try {
    switch (geom.type) {
      case 'Point': {
        if (!Array.isArray(geom.coordinates) || geom.coordinates.length < 2) return null;
        return { ...geom, coordinates: geom.coordinates.map(cleanCoordValue) };
      }
      case 'MultiPoint':
      case 'LineString': {
        const coords = (geom.coordinates || [])
          .filter((pt) => Array.isArray(pt) && pt.length >= 2)
          .map((pt) => pt.map(cleanCoordValue));
        if (!coords.length) return null;
        return { ...geom, coordinates: coords };
      }
      case 'MultiLineString':
      case 'Polygon': {
        const rings = (geom.coordinates || [])
          .map(cleanRing)
          .filter((r) => r.length >= (geom.type === 'Polygon' ? 3 : 2));
        if (!rings.length) return null;
        return { ...geom, coordinates: rings };
      }
      case 'MultiPolygon': {
        const polys = (geom.coordinates || [])
          .map((poly) => (poly || []).map(cleanRing).filter((r) => r.length >= 3))
          .filter((poly) => poly.length > 0);
        if (!polys.length) return null;
        return { ...geom, coordinates: polys };
      }
      case 'GeometryCollection': {
        const geos = (geom.geometries || [])
          .map(cleanGeometryCoords)
          .filter(Boolean);
        return geos.length ? { ...geom, geometries: geos } : null;
      }
      default:
        return null;
    }
  } catch {
    return null;
  }
}

/**
 * Returns true if the first sampled coordinate is clearly outside WGS84 bounds,
 * indicating a projected CRS (Lambert Maroc, UTM, etc.).
 */
function sampleFirstCoord(coords) {
  if (!Array.isArray(coords) || coords.length === 0) return null;
  if (typeof coords[0] === 'number') return coords; // leaf: [lng, lat, ...]
  return sampleFirstCoord(coords[0]); // recurse into nested arrays
}

function isOutOfWgs84Bounds(geojson) {
  const features = geojson?.features;
  if (!Array.isArray(features)) return false;
  for (const f of features) {
    const coords = f?.geometry?.coordinates;
    if (!coords) continue;
    const pair = sampleFirstCoord(coords);
    if (!pair || pair.length < 2) continue;
    const [x, y] = pair;
    if (typeof x === 'number' && typeof y === 'number' &&
        Number.isFinite(x) && Number.isFinite(y)) {
      return Math.abs(x) > 180 || Math.abs(y) > 90;
    }
  }
  return false;
}

function App() {

  const [secteurs, setSecteurs] = useState([]);
  const [filters, setFilters] = useState({ secteur: [] });
  const [searchQuery, setSearchQuery] = useState('');
  const [mapViewport, setMapViewport] = useState(null);
  const [geoJson, setGeoJson] = useState(null);
  const [titresGeoJson, setTitresGeoJson] = useState(null);
  const [previewGeoJson, setPreviewGeoJson] = useState(null);
  const [postgisGeoJson, setPostgisGeoJson] = useState(null);
  const [externalGeoJson, setExternalGeoJson] = useState(null);
  const [geoserverGeoJson, setGeoserverGeoJson] = useState(null);
  // Array of { layer, features[] } — one entry per active layer that intersects the click
  const [selectedLayerGroups, setSelectedLayerGroups] = useState([]);
  const [titreStats, setTitreStats] = useState({ total: 0, visible: 0, truncated: false });
  const [truncated, setTruncated] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [importing, setImporting] = useState(false);
  const [previewing, setPreviewing] = useState(false);
  const [importMessage, setImportMessage] = useState('');
  const [importError, setImportError] = useState('');
  const [postgisTables, setPostgisTables] = useState([]);
  const [selectedPostgisTables, setSelectedPostgisTables] = useState([]);
  const [showPostgisPanel, setShowPostgisPanel] = useState(false);
  const [postgisLoading, setPostgisLoading] = useState(false);
  const [postgisError, setPostgisError] = useState('');
  const [dataMode, setDataMode] = useState(DATA_MODES.TITRES);
  const [dbForm, setDbForm] = useState({
    host: 'localhost',
    port: '5432',
    database: 'gateone_immo_db',
    username: 'postgres',
    password: '',
  });
  const [dbSession, setDbSession] = useState(null);
  const [dbTables, setDbTables] = useState([]);
  const [selectedDbTables, setSelectedDbTables] = useState([]);
  const [dbConnecting, setDbConnecting] = useState(false);
  const [dbLoading, setDbLoading] = useState(false);
  const [dbError, setDbError] = useState('');
  const [planLayerName] = useState(getGeoServerLayerName());
  const [planQueryState, setPlanQueryState] = useState({ loading: false, error: null });
  const [visibleLayers, setVisibleLayers] = useState({
    titres: true, preview: true, postgis: true, external: true, geoserver: true,
  });
  // Imperative zoom triggered by titre search result
  const [zoomToBbox, setZoomToBbox] = useState(null);
  // Live GPS position info
  const [userLocation, setUserLocation] = useState(null);
  const [mobileSidebarOpen, setMobileSidebarOpen] = useState(false);
  const initialFitDone = useRef(false);
  const searchDebounceRef = useRef(null);
  const viewportDebounceRef = useRef(null);
  const externalActiveRef = useRef(false);

  useEffect(() => {
    fetchTitreSecteurs()
      .then(setSecteurs)
      .catch(() => setSecteurs(['Gueliz', 'Menara', 'Syba']));
  }, []);

  useEffect(() => {
    fetchTitreStats({})
      .then((stats) => setTitreStats((prev) => ({ ...prev, total: stats.total })))
      .catch(() => {});
  }, []);

  const buildQuery = useCallback(() => {
    if (!mapViewport) return null;
    return {
      secteur: filters.secteur,
      q: searchQuery,
      minLon: mapViewport.minLon,
      minLat: mapViewport.minLat,
      maxLon: mapViewport.maxLon,
      maxLat: mapViewport.maxLat,
      zoom: mapViewport.zoom,
    };
  }, [filters.secteur, searchQuery, mapViewport]);

  const resetMapState = useCallback(() => {
    setImportError('');
    initialFitDone.current = false;
  }, []);

  // All data sources that can be shown together
  const ALL_LAYER_DEFS = useMemo(() => {
    const layers = [];

    if (previewGeoJson?.features?.length) {
      layers.push({
        id: 'preview',
        label: 'Fichiers SIG importés',
        data: previewGeoJson,
        visible: visibleLayers.preview ?? true,
        paletteIdx: 1,
      });
    }

    if (externalGeoJson?.features?.length) {
      layers.push({
        id: 'external',
        label: `BD externe (${dbSession?.database || 'connectée'})`,
        data: externalGeoJson,
        visible: visibleLayers.external ?? true,
        paletteIdx: 2,
      });
    }

    if (titresGeoJson?.features?.length) {
      layers.push({
        id: 'titres',
        label: 'BD Backend (Titres)',
        data: titresGeoJson,
        visible: visibleLayers.titres ?? true,
        paletteIdx: 0,
      });
    }

    if (postgisGeoJson?.features?.length) {
      layers.push({
        id: 'postgis',
        label: 'PostGIS local',
        data: postgisGeoJson,
        visible: visibleLayers.postgis ?? true,
        paletteIdx: 3,
      });
    }

    if (geoserverGeoJson?.features?.length) {
      layers.push({
        id: 'geoserver',
        label: "Plan d'aménagement",
        data: geoserverGeoJson,
        visible: visibleLayers.geoserver ?? true,
        paletteIdx: 4,
      });
    }

    return layers;
  }, [dbSession, dataMode, externalGeoJson, previewGeoJson, titresGeoJson, postgisGeoJson, geoserverGeoJson, visibleLayers]);

  // Only the layers that are toggled on AND have data
  const mapLayers = useMemo(
    () => ALL_LAYER_DEFS
      .filter((l) => l.visible && l.data?.features?.length)
      .map((l) => ({ ...l, palette: LAYER_PALETTE[l.paletteIdx % LAYER_PALETTE.length] })),
    [ALL_LAYER_DEFS]
  );

  // Legacy combined view used only for the stats bar feature count
  const combinedGeoJson = useMemo(() => {
    const features = mapLayers.flatMap((l) => l.data?.features || []);
    return features.length ? { type: 'FeatureCollection', features } : null;
  }, [mapLayers]);

  // Flat set of all selected feature keys (for map highlighting)
  const selectedKeys = useMemo(() => {
    const keys = new Set();
    selectedLayerGroups.forEach((group) =>
      group.features.forEach((f) => keys.add(getFeatureKey(f)))
    );
    return keys;
  }, [selectedLayerGroups]);

  // --- Point-in-polygon helper (ray-casting for Polygon/MultiPolygon) ---
  function pointInRing(lng, lat, ring) {
    // Guard: ring must be a non-empty array of valid coordinate pairs
    if (!Array.isArray(ring) || ring.length < 3) return false;
    let inside = false;
    for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
      const pi = ring[i];
      const pj = ring[j];
      // Skip malformed coordinate pairs (null, undefined, or wrong length)
      if (!Array.isArray(pi) || pi.length < 2 || !Array.isArray(pj) || pj.length < 2) continue;
      const [xi, yi] = pi;
      const [xj, yj] = pj;
      if (xi == null || yi == null || xj == null || yj == null) continue;
      if (yi > lat !== yj > lat && lng < ((xj - xi) * (lat - yi)) / (yj - yi) + xi) {
        inside = !inside;
      }
    }
    return inside;
  }

  function pointInPolygonCoords(lng, lat, coords) {
    // coords[0] = outer ring, coords[1..] = holes
    if (!Array.isArray(coords) || !Array.isArray(coords[0])) return false;
    if (!pointInRing(lng, lat, coords[0])) return false;
    for (let h = 1; h < coords.length; h++) {
      if (Array.isArray(coords[h]) && pointInRing(lng, lat, coords[h])) return false;
    }
    return true;
  }

  function featureContainsPoint(feature, lng, lat) {
    // Guard: skip features without valid geometry or coordinates
    const geom = feature?.geometry;
    if (!geom || !geom.type || !Array.isArray(geom.coordinates)) return false;
    // Guard: skip if lat/lng are not valid numbers
    if (lng == null || lat == null || Number.isNaN(lng) || Number.isNaN(lat)) return false;
    const POINT_TOLERANCE = 0.0002; // ~20m
    try {
      if (geom.type === 'Point') {
        const [fx, fy] = geom.coordinates;
        if (fx == null || fy == null) return false;
        return Math.abs(fx - lng) < POINT_TOLERANCE && Math.abs(fy - lat) < POINT_TOLERANCE;
      }
      if (geom.type === 'MultiPoint') {
        return geom.coordinates.some((pt) => {
          if (!Array.isArray(pt) || pt[0] == null || pt[1] == null) return false;
          return Math.abs(pt[0] - lng) < POINT_TOLERANCE && Math.abs(pt[1] - lat) < POINT_TOLERANCE;
        });
      }
      if (geom.type === 'Polygon') return pointInPolygonCoords(lng, lat, geom.coordinates);
      if (geom.type === 'MultiPolygon') {
        return geom.coordinates.some((poly) => Array.isArray(poly) && pointInPolygonCoords(lng, lat, poly));
      }
    } catch {
      // Never crash on malformed geometry — just skip the feature
      return false;
    }
    return false;
  }


  const loadTitres = useCallback(async () => {
    if (dbSession || dataMode === DATA_MODES.EXTERNAL) return;
    const query = buildQuery();
    if (!query) return;

    setLoading(true);
    setError(null);

    try {
      const geoData = await fetchTitresGeoJson(query);
      setTitresGeoJson(geoData);
      setGeoJson(geoData);
      setTruncated(Boolean(geoData.truncated));
      setDataMode(DATA_MODES.TITRES);
    } catch (err) {
      setError(err.message);
    } finally {
      setLoading(false);
    }
  }, [buildQuery, dbSession, dataMode]);

  const loadPlanAmenagement = useCallback(async () => {
    setLoading(true);
    setError(null);

    try {
      const data = await fetchPlanAmenagementGeoJson(planLayerName);
      setGeoserverGeoJson(data);
      setGeoJson(data);
      setTruncated(false);
      setDataMode(DATA_MODES.GEOSERVER);
      setVisibleLayers((current) => ({ ...current, geoserver: true }));
      setSelectedLayerGroups([]);
      initialFitDone.current = false;
    } catch (err) {
      setError(err.message);
    } finally {
      setLoading(false);
    }
  }, [planLayerName]);

  const loadExternalGeoJson = useCallback(async () => {
    if (!dbSession || selectedDbTables.length === 0) return;

    setDbLoading(true);
    setLoading(true);
    setError(null);
    setDbError('');

    try {
      const data = await fetchDatabaseGeoJson(
        dbSession.sessionId,
        selectedDbTables,
        mapViewport
      );
      setExternalGeoJson(data);
      setGeoJson(data);
      setTruncated(Boolean(data.truncated));
      setDataMode(DATA_MODES.EXTERNAL);
      externalActiveRef.current = true;
      setVisibleLayers((current) => ({ ...current, external: true }));
      resetMapState();

      if (data.warnings?.length) {
        setImportMessage(data.warnings.join(' · '));
      } else {
        setImportMessage(
          `${data.features?.length || 0} entité(s) — ${(data.layers || selectedDbTables).join(', ')}`
        );
      }
    } catch (err) {
      setDbError(err.message);
      setError(err.message);
    } finally {
      setDbLoading(false);
      setLoading(false);
    }
  }, [dbSession, selectedDbTables, mapViewport, resetMapState]);

  useEffect(() => {
    if (dbSession || dataMode === DATA_MODES.EXTERNAL) return;
    if (dataMode !== DATA_MODES.TITRES || !mapViewport) return;

    if (searchDebounceRef.current) {
      clearTimeout(searchDebounceRef.current);
    }

    searchDebounceRef.current = setTimeout(() => {
      loadTitres();
    }, 300);

    return () => {
      if (searchDebounceRef.current) {
        clearTimeout(searchDebounceRef.current);
      }
    };
  }, [dataMode, mapViewport, dbSession, filters.secteur, searchQuery, loadTitres]);

  useEffect(() => {
    if (dataMode !== DATA_MODES.EXTERNAL || !mapViewport || !dbSession || !externalActiveRef.current) {
      return;
    }
    if (selectedDbTables.length === 0) {
      return;
    }

    if (viewportDebounceRef.current) {
      clearTimeout(viewportDebounceRef.current);
    }

    viewportDebounceRef.current = setTimeout(() => {
      loadExternalGeoJson();
    }, 450);

    return () => {
      if (viewportDebounceRef.current) {
        clearTimeout(viewportDebounceRef.current);
      }
    };
  }, [dataMode, mapViewport, dbSession, selectedDbTables, loadExternalGeoJson]);

  const togglePostgisTable = (table) => {
    setSelectedPostgisTables((current) =>
      current.includes(table)
        ? current.filter((item) => item !== table)
        : [...current, table]
    );
  };

  const toggleDbTable = (table) => {
    setSelectedDbTables((current) =>
      current.includes(table)
        ? current.filter((item) => item !== table)
        : [...current, table]
    );
  };

  const handlePostgisOpen = async () => {
    const nextState = !showPostgisPanel;
    setShowPostgisPanel(nextState);

    if (!nextState || postgisTables.length > 0) {
      return;
    }

    setPostgisLoading(true);
    setPostgisError('');

    try {
      const tables = await fetchPostgisTables();
      setPostgisTables(tables);
    } catch (err) {
      setPostgisError(err.message);
    } finally {
      setPostgisLoading(false);
    }
  };

  const handlePostgisApply = async () => {
    setLoading(true);
    setError(null);
    setPostgisError('');

    try {
      const data = await fetchPostgisGeoJson(selectedPostgisTables, mapViewport);
      setGeoJson(data);
      setTruncated(Boolean(data.truncated));
      setDataMode(DATA_MODES.POSTGIS);
      resetMapState();
      setImportMessage(
        `${data.features?.length || 0} entité(s) — ${(data.layers || selectedPostgisTables).join(', ')}`
      );
    } catch (err) {
      setPostgisError(err.message);
      setGeoJson(null);
      setDataMode(DATA_MODES.NONE);
    } finally {
      setLoading(false);
    }
  };

  const handleDbConnect = async () => {
    setDbConnecting(true);
    setDbError('');

    try {
      const result = await connectDatabase({
        host: dbForm.host,
        port: dbForm.port ? Number(dbForm.port) : 5432,
        database: dbForm.database,
        username: dbForm.username,
        password: dbForm.password,
      });

      setDbSession(result);
      setDbTables(result.tables || []);
      setSelectedDbTables([]);
      // Clear backend DB data & switch to EXTERNAL mode
      setTitresGeoJson(null);
      setGeoJson(null);
      setSelectedLayerGroups([]);
      setDataMode(DATA_MODES.EXTERNAL);
      setVisibleLayers((current) => ({ ...current, external: true }));
      setImportMessage(`Connecté à ${result.database} (${result.tableCount} table(s))`);
    } catch (err) {
      setDbError(err.message);
    } finally {
      setDbConnecting(false);
    }
  };

  const handleDbDisconnect = async () => {
    if (dbSession?.sessionId) {
      try {
        await disconnectDatabase(dbSession.sessionId);
      } catch {
        // ignore disconnect errors
      }
    }

    setDbSession(null);
    setDbTables([]);
    setSelectedDbTables([]);
    setExternalGeoJson(null);
    setSelectedLayerGroups([]);
    setDbError('');

    // Revert back to backend default DB (TITRES)
    setDataMode(DATA_MODES.TITRES);
    externalActiveRef.current = false;
    resetMapState();
  };

  const handleDbApply = () => {
    externalActiveRef.current = true;
    setDataMode(DATA_MODES.EXTERNAL);
    setError(null);
    setDbError('');
    loadExternalGeoJson();
  };

  const handleFeatureClick = useCallback((clickedFeature, latlng, originalEvent) => {
    if (!clickedFeature) return;
    setPlanQueryState({ loading: false, error: null });

    const isCtrl = Boolean(originalEvent?.ctrlKey || originalEvent?.metaKey);

    const lng = latlng?.lng ?? clickedFeature.geometry?.coordinates?.[0];
    const lat = latlng?.lat ?? clickedFeature.geometry?.coordinates?.[1];

    // Find all features from every visible layer that contain the clicked point,
    // sorted by surface area ascending (smallest area polygon = sub-zone first)
    const hitsByLayer = mapLayers
      .map((layer) => {
        const hits = (layer.data?.features || [])
          .filter((f) => featureContainsPoint(f, lng, lat))
          .sort((a, b) => getFeatureArea(a) - getFeatureArea(b));
        return { layer, features: hits };
      })
      .filter((g) => g.features.length > 0);

    // Fallback: Always include the directly clicked feature's layer group if not found by containment
    if (hitsByLayer.length === 0 && clickedFeature) {
      const clickedKey = getFeatureKey(clickedFeature);
      const sourceLayer = mapLayers.find((l) =>
        (l.data?.features || []).some((f) => getFeatureKey(f) === clickedKey)
      );
      if (sourceLayer) {
        hitsByLayer.push({ layer: sourceLayer, features: [clickedFeature] });
      }
    }

    if (hitsByLayer.length === 0) return;

    if (isCtrl) {
      // CTRL+CLICK: Multi-select / toggle sub-zones
      setSelectedLayerGroups((prevGroups) => {
        const nextGroups = prevGroups.map((g) => ({
          layer: g.layer,
          features: [...g.features],
        }));

        hitsByLayer.forEach(({ layer, features }) => {
          // Select the smallest sub-zone at the clicked location
          const subZone = features[0];
          const targetKey = getFeatureKey(subZone);

          let group = nextGroups.find((g) => g.layer.id === layer.id);
          if (!group) {
            group = { layer, features: [] };
            nextGroups.push(group);
          }

          const existingIdx = group.features.findIndex(
            (f) => getFeatureKey(f) === targetKey
          );

          if (existingIdx >= 0) {
            // Remove if already selected
            group.features.splice(existingIdx, 1);
          } else {
            // Add to selection
            group.features.push(subZone);
          }
        });

        return nextGroups.filter((g) => g.features.length > 0);
      });
    } else {
      // REGULAR CLICK: Select ONLY the smallest sub-zone per layer at clicked point
      const subZoneGroups = hitsByLayer.map(({ layer, features }) => ({
        layer,
        features: [features[0]], // Index 0 is the smallest sub-zone
      }));
      setSelectedLayerGroups(subZoneGroups);
    }
  }, [mapLayers]);

  const handlePlanMapClick = useCallback(async ({ lat, lng, mapState }) => {
    setPlanQueryState({ loading: true, error: null });

    try {
      const feature = await identifyPlanFeatureAtPoint(planLayerName, lat, lng, mapState);
      if (!feature) {
        setPlanQueryState({
          loading: false,
          error: 'Aucune zone trouvée à cet emplacement. Zoomez davantage ou cliquez au centre d\'une zone.',
        });
        return;
      }

      const singleGroup = [{ layer: { id: 'geoserver', label: "Plan d'aménagement", palette: LAYER_PALETTE[3] }, features: [feature] }];
      setSelectedLayerGroups(singleGroup);
      setPlanQueryState({ loading: false, error: null });
    } catch (err) {
      setPlanQueryState({ loading: false, error: err.message });
    }
  }, [planLayerName]);

  const handleCloseDetail = () => {
    setSelectedLayerGroups([]);
    setPlanQueryState({ loading: false, error: null });
  };

  const handleViewportChange = useCallback((viewport) => {
    setMapViewport(viewport);
  }, []);

  const handleImport = async (files, replace) => {
    if (!files || files.length === 0) return;
    setImporting(true);
    setImportError('');
    setImportMessage('');

    try {
      let totalImported = 0;
      const messages = [];
      for (const file of files) {
        try {
          const result = await importTitres(file, replace);
          messages.push(`${file.name}: ${result.message} (${result.format})`);
          totalImported += result.total || 0;
        } catch (errInner) {
          messages.push(`${file.name}: Erreur - ${errInner.message}`);
        }
      }

      setImportMessage(messages.join(' · '));
      setTitreStats((prev) => ({ ...prev, total: (prev.total || 0) + totalImported }));
      resetMapState();
      setDataMode(DATA_MODES.TITRES);
      await loadTitres();
    } catch (err) {
      setImportError(err.message);
    } finally {
      setImporting(false);
    }
  };

  const handlePreview = async (files) => {
    if (!files || files.length === 0) return;
    setPreviewing(true);
    setImportError('');
    setImportMessage('');

    const fileErrors = [];
    const perFileCollections = [];
    let totalFeatures = 0;

    // Separate pure-GeoJSON files (handled client-side) from everything else
    const geojsonFiles = files.filter((f) => /\.(geojson|json)$/i.test(f.name));
    const otherFiles   = files.filter((f) => !/\.(geojson|json)$/i.test(f.name));

    // ── 1. Process GeoJSON files locally (fast, no round-trip for standard WGS84)
    for (const file of geojsonFiles) {
      try {
        const text = await file.text();
        const sanitized = sanitizeGeoJsonText(text);
        let data = JSON.parse(sanitized);
        if (data.type === 'Feature') {
          data = { type: 'FeatureCollection', features: [data] };
        } else if (!data.features && data.type !== 'FeatureCollection') {
          throw new Error('Format GeoJSON non reconnu (manque "features")');
        }
        // If coordinates are projected, delegate to backend for reprojection
        if (isOutOfWgs84Bounds(data)) {
          console.info(`[${file.name}] Coordonnées hors WGS84 → reprojection via backend`);
          data = await previewGisFile(file);
        }
        const layerName = file.name.replace(/\.[^.]+$/, '');
        const validFeatures = buildValidFeatures(data.features, layerName, file.name);
        if (validFeatures.length === 0) {
          fileErrors.push(`${file.name}: aucune géométrie valide`);
          continue;
        }
        perFileCollections.push({ name: layerName, fileName: file.name, features: validFeatures });
        totalFeatures += validFeatures.length;
      } catch (err) {
        fileErrors.push(`${file.name}: ${err.message}`);
      }
    }

    // ── 2. Send all non-GeoJSON files together in one request
    //    (MapInfo TAB needs .DAT/.MAP/.ID in the same temp dir)
    if (otherFiles.length > 0) {
      try {
        const data = await previewGisFile(otherFiles);
        if (!data?.features || !Array.isArray(data.features)) {
          throw new Error('Aucune entité trouvée dans ces fichiers');
        }
        // Use the name of the first "primary" file as the layer name
        const primaryFile = otherFiles.find((f) =>
          /\.(tab|shp|dxf|kml|kmz|gpkg|gml|gpx|csv)$/i.test(f.name)
        ) || otherFiles[0];
        const layerName = primaryFile.name.replace(/\.[^.]+$/, '');
        const validFeatures = buildValidFeatures(data.features, layerName, primaryFile.name);
        if (validFeatures.length === 0) {
          fileErrors.push(`${primaryFile.name}: aucune géométrie valide`);
        } else {
          perFileCollections.push({ name: layerName, fileName: primaryFile.name, features: validFeatures });
          totalFeatures += validFeatures.length;
        }
      } catch (err) {
        const names = otherFiles.map((f) => f.name).join(', ');
        fileErrors.push(`${names}: ${err.message}`);
      }
    }

    if (perFileCollections.length === 0) {
      setImportError(fileErrors.join(' · ') || 'Aucun fichier valide');
      setPreviewing(false);
      return;
    }

    const combined = {
      type: 'FeatureCollection',
      features: perFileCollections.flatMap((c) => c.features),
    };

    setPreviewGeoJson(combined);
    setGeoJson(combined);
    setTruncated(false);
    setDataMode(DATA_MODES.PREVIEW);
    setVisibleLayers((current) => ({ ...current, preview: true }));
    resetMapState();

    const fileNames = perFileCollections.map((c) => c.fileName).join(', ');
    const errorSuffix = fileErrors.length ? ` (${fileErrors.length} erreur(s): ${fileErrors.join('; ')})` : '';
    setImportMessage(`${totalFeatures} entité(s) affichée(s) — ${fileNames}${errorSuffix}`);
    setPreviewing(false);
  };

  /** Sanitize and stamp features with layer/sourceFile metadata. */
  function buildValidFeatures(rawFeatures, layerName, fileName) {
    const valid = [];
    for (const feature of rawFeatures) {
      if (!feature || feature.type !== 'Feature') continue;
      if (!feature.geometry || !feature.geometry.type) continue;
      const cleanedGeom = cleanGeometryCoords(feature.geometry);
      if (!cleanedGeom) continue;
      valid.push({
        ...feature,
        geometry: cleanedGeom,
        properties: {
          ...(feature.properties || {}),
          _layer: (feature.properties?._layer) || layerName,
          _sourceFile: fileName,
        },
      });
    }
    return valid;
  }

  const handleZoomTo = useCallback((bbox) => {
    setZoomToBbox({ ...bbox, _t: Date.now() }); // force re-trigger even for same bbox
  }, []);

  const handleUserLocation = useCallback((loc) => {
    setUserLocation(loc); // null when tracking stopped
  }, []);

  // When a titre search result is selected, show its detail panel
  const handleSelectTitre = useCallback(async (result) => {
    if (!result?.id) return;
    try {
      const { fetchTitreById } = await import('./api/titreApi');
      const titre = await fetchTitreById(result.id);
      const syntheticFeature = {
        type: 'Feature',
        geometry: null,
        properties: { ...titre, _layer: 'Titre F', id: result.id },
      };
      setSelectedLayerGroups([{
        layer: { id: 'titref', label: 'Titre Foncier', palette: LAYER_PALETTE[0] },
        features: [syntheticFeature],
      }]);
      if (result.minLon != null) handleZoomTo(result);
    } catch { /* ignore */ }
  }, [handleZoomTo]);

  const displayedCount = useMemo(
    () => mapLayers.reduce((count, l) => count + (l.data?.features?.length || 0), 0),
    [mapLayers]
  );

  const emptyMessage = useMemo(() => {
    if (dbSession && (!externalGeoJson || !externalGeoJson.features?.length)) {
      return `Connecté à la base "${dbSession.database}". Cochez des tables dans le panneau ci-contre et cliquez sur "Afficher sur la carte".`;
    }
    if (dataMode === DATA_MODES.NONE) {
      return 'Connectez une base, importez un fichier ou sélectionnez des tables PostGIS.';
    }
    return null;
  }, [dbSession, externalGeoJson, dataMode]);

  return (
    <div className={`app ${mobileSidebarOpen ? 'mobile-sidebar-active' : ''}`}>
      {/* Mobile top bar for menu toggle */}
      <div className="mobile-header-bar">
        <button
          type="button"
          className="mobile-menu-btn"
          onClick={() => setMobileSidebarOpen((prev) => !prev)}
        >
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
            {mobileSidebarOpen ? (
              <path d="M18 6L6 18M6 6l12 12" />
            ) : (
              <path d="M4 6h16M4 12h16M4 18h16" />
            )}
          </svg>
          <span>Menu</span>
        </button>
        <div className="mobile-logo-title">
          <span>🗺️ Orchid Island</span>
        </div>
      </div>

      {mobileSidebarOpen && (
        <div className="mobile-backdrop" onClick={() => setMobileSidebarOpen(false)} />
      )}

      <FilterSidebar
        isOpenMobile={mobileSidebarOpen}
        onCloseMobile={() => setMobileSidebarOpen(false)}
        secteurs={secteurs}
        filters={filters}
        onFilterChange={setFilters}
        titreStats={titreStats}
        truncated={truncated}
        displayedCount={displayedCount}
        onImport={handleImport}
        onPreview={handlePreview}
        importing={importing}
        previewing={previewing}
        importMessage={importMessage}
        importError={importError}
        postgisTables={postgisTables}
        selectedPostgisTables={selectedPostgisTables}
        showPostgisPanel={showPostgisPanel}
        onPostgisToggle={togglePostgisTable}
        onPostgisOpen={handlePostgisOpen}
        onPostgisApply={handlePostgisApply}
        postgisLoading={postgisLoading}
        postgisError={postgisError}
        dbForm={dbForm}
        onDbFormChange={setDbForm}
        onDbConnect={handleDbConnect}
        onDbDisconnect={handleDbDisconnect}
        dbSession={dbSession}
        dbConnecting={dbConnecting}
        dbError={dbError}
        dbTables={dbTables}
        selectedDbTables={selectedDbTables}
        onDbTableToggle={toggleDbTable}
        onDbApply={handleDbApply}
        dbLoading={dbLoading}
        onLoadPlanAmenagement={loadPlanAmenagement}
        planLayerName={planLayerName}
        visibleLayers={visibleLayers}
        onToggleLayer={(layer) => setVisibleLayers((current) => ({ ...current, [layer]: !current[layer] }))}
        mapLayers={mapLayers}
        onZoomTo={handleZoomTo}
        onSelectTitre={handleSelectTitre}
      />

      <main className="map-area">
        <header className="map-toolbar">
          <div className="search-box">
            <svg className="search-icon" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
              <circle cx="11" cy="11" r="7" />
              <path d="M20 20l-3-3" />
            </svg>
            <input
              type="search"
              placeholder="Rechercher par mappe, titre F, numéro..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && dataMode !== DATA_MODES.TITRES) {
                  setDataMode(DATA_MODES.TITRES);
                }
              }}
            />
          </div>
        </header>

        {(mapLayers.length > 0 || selectedLayerGroups.length > 0) && (
          <div className="map-stats-bar">
            <span>{displayedCount.toLocaleString('fr-FR')} entité(s)</span>
            {mapLayers.map((layer) => (
              <span key={layer.id} className="map-stats-layer">
                <span
                  className="layer-swatch-dot"
                  style={{ background: layer.palette.fill, borderColor: layer.palette.stroke }}
                />
                {layer.label}
              </span>
            ))}
            {selectedLayerGroups.length > 0 && (
              <>
                <span className="map-stats-divider">·</span>
                <span className="map-stats-selected">
                  {selectedLayerGroups.reduce((n, g) => n + g.features.length, 0)} sélectionnée(s)
                </span>
              </>
            )}
          </div>
        )}

        <div className="map-container">
          {(loading || dbLoading) && (
            <div className="map-overlay loading-banner">
              <div className="loading-banner-header">
                <div className="loading-banner-icon">
                  <span className="geo-radar-pulse" />
                  <span className="btn-spinner" />
                </div>
                <div className="loading-banner-text">
                  <strong>Chargement des données en cours...</strong>
                  <span>Récupération et affichage des entités géométriques</span>
                </div>
              </div>
              <div className="loading-progress-line" />
            </div>
          )}
          {error && <div className="map-overlay error">{error}</div>}
          {!geoJson && !loading && emptyMessage && (
            <div className="map-overlay info">{emptyMessage}</div>
          )}
          {truncated && !loading && (
            <div className="map-overlay warning">
              Limite d&apos;affichage atteinte — zoomez pour plus de détails
            </div>
          )}
          {planQueryState.loading && (
            <div className="map-overlay info">Identification de la zone...</div>
          )}
          {planQueryState.error && dataMode === DATA_MODES.GEOSERVER && selectedLayerGroups.length === 0 && (
            <div className="map-overlay warning">{planQueryState.error}</div>
          )}
          {userLocation && (
            <div className="geo-info-card">
              <div className="geo-info-row">
                <span className="geo-info-icon">📍</span>
                <div className="geo-info-coords">
                  <span>{userLocation.lat.toFixed(6)}°N</span>
                  <span>{userLocation.lng.toFixed(6)}°E</span>
                </div>
              </div>
              {userLocation.accuracy != null && (
                <div className="geo-info-pill">±{Math.round(userLocation.accuracy)} m</div>
              )}
              {userLocation.altitude != null && (
                <div className="geo-info-pill">Alt. {Math.round(userLocation.altitude)} m</div>
              )}
              {userLocation.speed != null && userLocation.speed > 0 && (
                <div className="geo-info-pill">{(userLocation.speed * 3.6).toFixed(1)} km/h</div>
              )}
            </div>
          )}
          <ZoneMap
            layers={mapLayers}
            selectedKeys={selectedKeys}
            onFeatureClick={handleFeatureClick}
            onViewportChange={handleViewportChange}
            fitBoundsOnLoad={!initialFitDone.current && mapLayers.length > 0}
            onInitialFit={() => { initialFitDone.current = true; }}
            wmsLayerName={dataMode === DATA_MODES.GEOSERVER ? planLayerName : null}
            planClickEnabled={dataMode === DATA_MODES.GEOSERVER}
            onPlanMapClick={handlePlanMapClick}
            zoomToBbox={zoomToBbox}
            onUserLocation={handleUserLocation}
          />
        </div>

        <footer className="map-footer">
          <span className="footer-brand">Orchid Island</span>
          <span>Leaflet · GeoServer WMS/WFS · OpenStreetMap</span>
        </footer>
      </main>

      {selectedLayerGroups.length > 0 && (
        <FeatureDetailPanel
          layerGroups={selectedLayerGroups}
          dataMode={dataMode}
          onClose={handleCloseDetail}
        />
      )}
    </div>
  );
}

export default App;
