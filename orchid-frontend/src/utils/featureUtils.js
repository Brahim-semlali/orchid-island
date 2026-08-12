const TITLE_KEYS = [
  'name', 'nom', 'commune', 'label', 'libelle',
  'Libelle', 'Nom', 'Commune', 'mappe', 'Mappe',
];

const PLAN_ZONE_TYPE_KEYS = [
  'code_zone', 'CODE_ZONE', 'codeZone', 'Code_Zone',
  'type_zone', 'TYPE_ZONE', 'typeZone',
  'zone', 'ZONE', 'Zone',
  'usage', 'USAGE', 'Usage',
  'designation', 'Designation', 'DESIGNATION',
  'reglement', 'Reglement', 'REGLEMENT',
  'classe_equipement', 'Classe_Equipement',
];

const PLAN_ZONE_DETAIL_KEYS = [
  'observation', 'Observation', 'OBSERVATION',
  'code_equipement', 'Code_Equipement', 'CODE_EQUIPEMENT',
  'habillage', 'Habillage',
  'cos', 'COS', 'ces', 'CES', 'hauteur', 'Hauteur', 'HAUTEUR',
  'secteur', 'Secteur', 'SECTEUR', 'commune', 'Commune',
  'surface', 'Surface', 'shape_area', 'shapeArea', 'SHAPE_AREA',
  'description', 'desc', 'Desc',
];

const HIDDEN_KEYS = new Set(['_layer', 'geojson_geom', 'WKT', 'wkt', 'the_geom']);

export function getFeatureId(feature) {
  if (!feature?.properties) return null;
  const props = feature.properties;
  return props.id ?? props.ID ?? props.gid ?? props.ogc_fid ?? props.fid ?? null;
}

function getRingArea(ring) {
  if (!Array.isArray(ring) || ring.length < 3) return 0;
  let area = 0;
  for (let i = 0; i < ring.length; i++) {
    const j = (i + 1) % ring.length;
    const p1 = ring[i];
    const p2 = ring[j];
    if (Array.isArray(p1) && Array.isArray(p2) && p1[0] != null && p1[1] != null && p2[0] != null && p2[1] != null) {
      area += (p1[0] * p2[1]) - (p2[0] * p1[1]);
    }
  }
  return Math.abs(area / 2);
}

export function getFeatureArea(feature) {
  const geom = feature?.geometry;
  if (!geom || !geom.type || !geom.coordinates) return 0;
  try {
    switch (geom.type) {
      case 'Point':
      case 'MultiPoint':
      case 'LineString':
      case 'MultiLineString':
        return 0;
      case 'Polygon':
        return getRingArea(geom.coordinates[0]);
      case 'MultiPolygon':
        return geom.coordinates.reduce((acc, poly) => acc + (Array.isArray(poly) ? getRingArea(poly[0]) : 0), 0);
      case 'GeometryCollection':
        return (geom.geometries || []).reduce((acc, g) => acc + getFeatureArea({ geometry: g }), 0);
      default:
        return 0;
    }
  } catch {
    return 0;
  }
}

export function getFeatureKey(feature) {
  const id = getFeatureId(feature);
  if (id != null) return `id:${id}`;

  const layer = feature?.properties?._layer || 'feature';
  const title = getFeatureTitle(feature);
  const coords = JSON.stringify(feature?.geometry?.coordinates ?? '');
  return `${layer}:${title}:${coords.slice(0, 80)}`;
}

export function formatTitreFromProps(props) {
  if (!props) return null;

  // 1. Explicit full title fields containing digits (e.g., "T/47860/04" or "47860/04")
  const explicitTitre = props.num_titre ?? props.NUM_TITRE ?? props.titre_foncier ?? props.TITRE_FONCIER ?? props.titre ?? props.TITRE ?? props.tf ?? props.TF ?? props.num_tf ?? props.NUM_TF ?? props.numero_tf;
  if (explicitTitre != null && String(explicitTitre).trim() !== '') {
    const str = String(explicitTitre).trim();
    if (/\d/.test(str)) {
      const prefix = props.nature || (props.titref && String(props.titref).length <= 3 ? props.titref : null);
      if (prefix && !str.toUpperCase().startsWith(String(prefix).toUpperCase())) {
        return `${prefix}/${str}`;
      }
      return str;
    }
  }

  // 2. Structured fields: nature/titref + num + indice + complement
  const nature = props.nature || (typeof props.titref === 'string' && props.titref.length <= 3 ? props.titref : null);
  const num = props.num ?? props.NUM ?? props.numero ?? props.Numero ?? props.num_titre ?? props.NUM_TITRE;
  const indice = props.indice ?? props.INDICE;
  const complement = props.complement ?? props.COMPLEMENT;

  if (num != null && String(num).trim() !== '' && String(num).trim() !== '0') {
    const parts = [nature, num, indice, complement].filter((v) => v != null && String(v).trim() !== '' && String(v).trim() !== '0');
    return parts.join('/');
  }

  // 3. Fallback if titref has digits or is long (> 3 chars)
  if (props.titref && String(props.titref).trim()) {
    const s = String(props.titref).trim();
    if (s.length > 3 || /\d/.test(s)) return s;
  }

  return null;
}

export function getFeatureTitle(feature) {
  if (!feature?.properties) return 'Entité sélectionnée';
  const props = feature.properties;

  // Try formatting as Titre Foncier first
  const titreFoncier = formatTitreFromProps(props);
  if (titreFoncier) return titreFoncier;

  for (const key of TITLE_KEYS) {
    const value = props[key];
    if (value != null && String(value).trim()) {
      const valStr = String(value).trim();
      if (valStr.length > 1 || !/[a-zA-Z]/.test(valStr)) {
        return valStr;
      }
    }
  }

  const num = props.num ?? props.Num ?? props.num_titre ?? props.NUM_TITRE;
  if (num != null) return `N° ${num}`;

  const layer = props._layer;
  if (layer) return layer;

  return 'Entité sélectionnée';
}

export function getFeatureSubtitle(feature) {
  const props = feature?.properties || {};

  const parts = [];
  if (props.statut_foncier || props.statutFoncier || props.statut) {
    parts.push(props.statut_foncier || props.statutFoncier || props.statut);
  }
  if (props.mappe) parts.push(`Mappe ${props.mappe}`);
  if (props.secteur) parts.push(props.secteur);
  if (props.code_zone) parts.push(`Zone ${props.code_zone}`);

  if (parts.length > 0) return parts.join(' · ');

  const planZone = getPlanZoneType(props);
  if (planZone) return planZone;

  return props._layer || '';
}

export function getPlanZoneType(properties = {}) {
  for (const key of PLAN_ZONE_TYPE_KEYS) {
    const value = properties[key];
    if (value != null && String(value).trim()) {
      return formatPlanZoneLabel(String(value).trim());
    }
  }
  return null;
}

export function formatPlanZoneLabel(value) {
  if (!value) return null;
  return value
    .replace(/_/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

export function getPlanZoneDetails(properties = {}) {
  if (!properties) return [];

  const usedKeys = new Set(PLAN_ZONE_TYPE_KEYS);
  return Object.entries(properties)
    .filter(([key, value]) => !usedKeys.has(key)
      && !HIDDEN_KEYS.has(key)
      && PLAN_ZONE_DETAIL_KEYS.some((candidate) => candidate.toLowerCase() === key.toLowerCase())
      && value != null
      && String(value).trim() !== '')
    .map(([key, value]) => ({
      key,
      label: formatPropertyLabel(key),
      value: formatPropertyValue(value),
    }))
    .sort((a, b) => a.label.localeCompare(b.label, 'fr'));
}

export function isPlanAmenagementFeature(feature) {
  const props = feature?.properties || {};
  if (formatTitreFromProps(props) || props.num_titre || props.statut_foncier || props.statutFoncier) {
    return false;
  }
  return Boolean(getPlanZoneType(props) || props.Designation || props.Classe_Equipement);
}

export function getTitreSummaryCards(feature) {
  const props = feature?.properties;
  if (!props) return [];

  const formattedTitre = formatTitreFromProps(props);
  const cards = [];

  if (formattedTitre) {
    cards.push({ label: 'Titre Foncier', value: formattedTitre });
  }

  const statut = props.statut_foncier ?? props.statutFoncier ?? props.statut ?? props.STATUT_FONCIER;
  if (statut != null && String(statut).trim()) {
    cards.push({ label: 'Statut Foncier', value: String(statut).trim() });
  }

  const surfCalc = props.surface_calc ?? props.surfaceCalc ?? props.surfCalc ?? props.surf_calc ?? props.SURFACE_CALC;
  if (surfCalc != null && Number.isFinite(Number(surfCalc))) {
    cards.push({ label: 'Surface calculée', value: `${formatNumber(Number(surfCalc))} m²` });
  }

  const surfAdop = props.surface_adoptee ?? props.surfaceAdoptee ?? props.surfAdop ?? props.surf_adop ?? props.SURFACE_ADOPTEE;
  if (surfAdop != null && Number.isFinite(Number(surfAdop))) {
    cards.push({ label: 'Surface adoptée', value: `${formatNumber(Number(surfAdop))} m²` });
  }

  const codeZone = props.code_zone ?? props.codeZone ?? props.CODE_ZONE;
  if (codeZone != null && String(codeZone).trim()) {
    cards.push({ label: 'Code Zone', value: String(codeZone).trim() });
  }

  const mappe = props.mappe ?? props.MAPPE;
  if (mappe != null && String(mappe).trim()) {
    cards.push({ label: 'Mappe', value: String(mappe).trim() });
  }

  const secteur = props.secteur ?? props.SECTEUR;
  if (secteur != null && String(secteur).trim()) {
    cards.push({ label: 'Secteur', value: String(secteur).trim() });
  }

  return cards;
}

export function getGeometryLabel(feature) {
  const type = feature?.geometry?.type;
  if (!type) return 'Géométrie inconnue';

  const labels = {
    Point: 'Point',
    MultiPoint: 'Multi-point',
    LineString: 'Ligne',
    MultiLineString: 'Multi-ligne',
    Polygon: 'Polygone',
    MultiPolygon: 'Multi-polygone',
    GeometryCollection: 'Collection',
  };

  return labels[type] || type;
}

export function getDisplayProperties(feature) {
  if (!feature?.properties) return [];

  return Object.entries(feature.properties)
    .filter(([key, value]) => !HIDDEN_KEYS.has(key) && value != null && String(value).trim() !== '')
    .map(([key, value]) => ({
      key,
      label: formatPropertyLabel(key),
      value: formatPropertyValue(value),
    }))
    .sort((a, b) => a.label.localeCompare(b.label, 'fr'));
}

export function formatPropertyLabel(key) {
  return key
    .replace(/_/g, ' ')
    .replace(/([a-z])([A-Z])/g, '$1 $2')
    .replace(/\b\w/g, (char) => char.toUpperCase());
}

export function formatPropertyValue(value) {
  if (value == null) return '—';
  if (typeof value === 'number') {
    return new Intl.NumberFormat('fr-FR', { maximumFractionDigits: 4 }).format(value);
  }
  return String(value);
}

export function formatNumber(value) {
  if (value == null) return '—';
  return new Intl.NumberFormat('fr-FR', { maximumFractionDigits: 2 }).format(value);
}

export function formatTitreLabel(titre) {
  if (!titre) return '—';
  const parts = [titre.nature, titre.num, titre.indice, titre.complement].filter(Boolean);
  return parts.length > 0 ? parts.join('/') : titre.titref || titre.mappe || '—';
}
