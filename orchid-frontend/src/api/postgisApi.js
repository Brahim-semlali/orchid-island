const API_BASE = process.env.REACT_APP_API_URL || 'http://localhost:9091';

export async function fetchPostgisTables() {
  const response = await fetch(`${API_BASE}/api/postgis/tables`);
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.error || 'Impossible de charger les tables PostGIS');
  }
  return response.json();
}

export async function fetchPostgisGeoJson(tables = [], viewport = null) {
  const query = new URLSearchParams();
  tables.forEach((table) => query.append('tables', table));

  if (viewport) {
    query.append('minLon', viewport.minLon);
    query.append('minLat', viewport.minLat);
    query.append('maxLon', viewport.maxLon);
    query.append('maxLat', viewport.maxLat);
    if (viewport.zoom != null) {
      query.append('zoom', viewport.zoom);
    }
  }

  const suffix = query.toString() ? `?${query}` : '';
  const response = await fetch(`${API_BASE}/api/postgis/geojson${suffix}`);
  const body = await response.json().catch(() => ({}));

  if (!response.ok) {
    throw new Error(body.error || 'Impossible de charger les couches PostGIS');
  }

  return body;
}
