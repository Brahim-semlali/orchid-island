const API_BASE = process.env.REACT_APP_API_URL || 'http://localhost:9091';

export async function connectDatabase({ host, port, database, username, password }) {
  const response = await fetch(`${API_BASE}/api/database/connect`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ host, port, database, username, password }),
  });

  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.error || 'Connexion à la base échouée');
  }

  return response.json();
}

export async function fetchDatabaseTables(sessionId) {
  const response = await fetch(`${API_BASE}/api/database/${sessionId}/tables`);
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.error || 'Impossible de charger les tables');
  }
  return response.json();
}

export async function fetchDatabaseGeoJson(sessionId, tables = [], viewport = null) {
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

  const response = await fetch(`${API_BASE}/api/database/${sessionId}/geojson?${query}`);
  const body = await response.json().catch(() => ({}));

  if (!response.ok) {
    throw new Error(body.error || 'Impossible de charger les géométries');
  }

  return body;
}

export async function disconnectDatabase(sessionId) {
  await fetch(`${API_BASE}/api/database/${sessionId}`, { method: 'DELETE' });
}
