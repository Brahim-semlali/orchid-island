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

export async function fetchTitresGeoJson(filters = {}) {
  const response = await fetch(`${API_BASE}/api/titres/geojson${buildQuery(filters)}`);
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.error || `Impossible de charger les titres (${response.status})`);
  }
  return response.json();
}

export async function fetchTitreStats(filters = {}) {
  const response = await fetch(`${API_BASE}/api/titres/stats${buildQuery(filters)}`);
  if (!response.ok) {
    throw new Error('Impossible de charger les statistiques');
  }
  return response.json();
}

export async function fetchTitreSecteurs() {
  const response = await fetch(`${API_BASE}/api/titres/secteurs`);
  if (!response.ok) {
    throw new Error('Impossible de charger les secteurs');
  }
  return response.json();
}

export async function searchTitres({ q = '', secteur = [], limit = 50 } = {}) {
  const params = new URLSearchParams();
  if (q) params.set('q', q);
  secteur.forEach((s) => params.append('secteur', s));
  params.set('limit', String(limit));
  const response = await fetch(`${API_BASE}/api/titres/search?${params.toString()}`);
  if (!response.ok) throw new Error('Recherche impossible');
  return response.json();
}

export async function fetchTitreById(id) {
  const response = await fetch(`${API_BASE}/api/titres/${id}`);
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.error || 'Titre introuvable');
  }
  return response.json();
}

export async function importTitres(file, replace = true) {
  const formData = new FormData();
  formData.append('file', file);
  formData.append('replace', String(replace));

  const response = await fetch(`${API_BASE}/api/titres/import`, {
    method: 'POST',
    body: formData,
  });

  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.error || `Import échoué (${response.status})`);
  }

  return response.json();
}
