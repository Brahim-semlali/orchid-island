const API_BASE = process.env.REACT_APP_API_URL || 'http://localhost:9091';
const DEFAULT_LAYER = process.env.REACT_APP_GEOSERVER_LAYER || 'workspace:plan_amenagement';

export function getGeoServerApiBase() {
  return API_BASE;
}

function buildQuery(params) {
  const searchParams = new URLSearchParams();
  Object.entries(params).forEach(([key, value]) => {
    if (value === undefined || value === null || value === '') return;
    if (Array.isArray(value)) {
      value.forEach((item) => searchParams.append(key, item));
    } else {
      searchParams.append(key, value);
    }
  });

  const query = searchParams.toString();
  return query ? `?${query}` : '';
}

async function fetchGeoServerJson(path, params, errorMessage) {
  const response = await fetch(`${API_BASE}/api/geoserver/${path}${buildQuery(params)}`);

  if (!response.ok) {
    const body = await response.text().catch(() => '');
    throw new Error(body || errorMessage);
  }

  const contentType = response.headers.get('content-type') || '';
  if (!contentType.includes('json')) {
    const body = await response.text().catch(() => '');
    throw new Error(body || errorMessage);
  }

  return response.json();
}

export async function fetchPlanAmenagementGeoJson(layerName = DEFAULT_LAYER) {
  return fetchGeoServerJson('wfs', {
    service: 'WFS',
    version: '2.0.0',
    request: 'GetFeature',
    typeNames: layerName,
    outputFormat: 'application/json',
  }, `Impossible de charger ${layerName} depuis GeoServer`);
}

export async function fetchPlanFeatureAtPoint(layerName, lat, lng, buffer = 0.00008) {
  const minLon = lng - buffer;
  const minLat = lat - buffer;
  const maxLon = lng + buffer;
  const maxLat = lat + buffer;

  const data = await fetchGeoServerJson('wfs', {
    service: 'WFS',
    version: '2.0.0',
    request: 'GetFeature',
    typeNames: layerName,
    outputFormat: 'application/json',
    count: 5,
    bbox: `${minLon},${minLat},${maxLon},${maxLat},EPSG:4326`,
  }, `Impossible d'interroger ${layerName} à ce point`);

  const features = data?.features || [];
  if (features.length === 0) {
    return null;
  }

  return features[0];
}

export async function fetchWmsFeatureInfo({
  layerName,
  lat,
  lng,
  bounds,
  size,
}) {
  const width = Math.max(1, Math.round(size?.width || 800));
  const height = Math.max(1, Math.round(size?.height || 600));
  const west = bounds.west;
  const south = bounds.south;
  const east = bounds.east;
  const north = bounds.north;

  const x = Math.round(((lng - west) / (east - west)) * width);
  const y = Math.round(((north - lat) / (north - south)) * height);

  const data = await fetchGeoServerJson('wms', {
    service: 'WMS',
    version: '1.1.1',
    request: 'GetFeatureInfo',
    layers: layerName,
    query_layers: layerName,
    info_format: 'application/json',
    feature_count: 5,
    x: Math.min(Math.max(x, 0), width - 1),
    y: Math.min(Math.max(y, 0), height - 1),
    width,
    height,
    srs: 'EPSG:4326',
    bbox: `${west},${south},${east},${north}`,
  }, `Impossible d'interroger la couche ${layerName} à ce point`);

  const features = data?.features || [];
  if (features.length === 0) {
    return null;
  }

  return features[0];
}

export async function identifyPlanFeatureAtPoint(layerName, lat, lng, mapState) {
  try {
    const wfsFeature = await fetchPlanFeatureAtPoint(layerName, lat, lng);
    if (wfsFeature) {
      return wfsFeature;
    }
  } catch {
    // WFS point query failed, try WMS GetFeatureInfo below.
  }

  if (!mapState?.bounds || !mapState?.size) {
    return null;
  }

  return fetchWmsFeatureInfo({
    layerName,
    lat,
    lng,
    bounds: mapState.bounds,
    size: mapState.size,
  });
}

export function getGeoServerLayerName() {
  return DEFAULT_LAYER;
}
