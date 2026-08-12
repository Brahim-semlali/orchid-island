const API_BASE = process.env.REACT_APP_API_URL || 'http://localhost:9091';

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

export async function fetchZonesGeoJson(filters = {}) {
  const response = await fetch(`${API_BASE}/api/zones/geojson${buildQuery(filters)}`);
  if (!response.ok) {
    throw new Error('Impossible de charger les zones');
  }
  return response.json();
}

export async function fetchZoneById(id) {
  const response = await fetch(`${API_BASE}/api/zones/${id}`);
  if (!response.ok) {
    throw new Error('Zone introuvable');
  }
  return response.json();
}

export async function fetchZoneStats(filters = {}) {
  const response = await fetch(`${API_BASE}/api/zones/stats${buildQuery(filters)}`);
  if (!response.ok) {
    throw new Error('Impossible de charger les statistiques');
  }
  return response.json();
}

export async function fetchSecteurs() {
  const response = await fetch(`${API_BASE}/api/zones/secteurs`);
  if (!response.ok) {
    throw new Error('Impossible de charger les secteurs');
  }
  return response.json();
}
