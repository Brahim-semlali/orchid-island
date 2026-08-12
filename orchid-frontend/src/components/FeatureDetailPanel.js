import { useEffect, useState } from 'react';
import { fetchTitreById } from '../api/titreApi';
import {
  formatNumber,
  formatPropertyLabel,
  formatPropertyValue,
  formatTitreLabel,
  getDisplayProperties,
  getFeatureSubtitle,
  getFeatureTitle,
  getGeometryLabel,
  getPlanZoneDetails,
  getPlanZoneType,
  getTitreSummaryCards,
  isPlanAmenagementFeature,
} from '../utils/featureUtils';

// ─── Single-feature section ───────────────────────────────────────────────────
function FeatureSection({ feature, layerLabel, palette, dataMode }) {
  const [titre, setTitre] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);

  const titreId = feature?.properties?.id ?? feature?.properties?.ID;
  const useTitreApi = dataMode === 'titres' && titreId != null;

  useEffect(() => {
    if (!useTitreApi) { setTitre(null); setError(null); setLoading(false); return; }
    setLoading(true);
    setError(null);
    fetchTitreById(titreId)
      .then(setTitre)
      .catch((err) => setError(err.message))
      .finally(() => setLoading(false));
  }, [titreId, useTitreApi]);

  const isPlanMode = dataMode === 'geoserver' || isPlanAmenagementFeature(feature);
  const planZoneType = getPlanZoneType(feature.properties);
  const planZoneDetails = getPlanZoneDetails(feature.properties);
  const titreCards = getTitreSummaryCards(feature);
  const properties = getDisplayProperties(feature);

  const title = useTitreApi && titre
    ? formatTitreLabel(titre)
    : (isPlanMode && planZoneType ? planZoneType : getFeatureTitle(feature));

  const subtitle = useTitreApi && titre
    ? (titre.titref || titre.mappe || titre.secteur || '')
    : getFeatureSubtitle(feature);

  return (
    <div className="feature-section-block">
      {/* Colored layer header */}
      <div
        className="feature-section-header"
        style={{ borderLeftColor: palette.stroke, background: `${palette.fill}18` }}
      >
        <span
          className="feature-section-dot"
          style={{ background: palette.fill, borderColor: palette.stroke }}
        />
        <div className="feature-section-header-text">
          <span className="feature-section-layer">{layerLabel}</span>
          <span className="feature-section-geom">{getGeometryLabel(feature)}</span>
        </div>
      </div>

      <div className="feature-section-body">
        <h3 className="feature-section-title">{title}</h3>
        {subtitle && <p className="feature-section-subtitle">{subtitle}</p>}

        {loading && (
          <div className="detail-loading">
            <span className="spinner" /> Chargement...
          </div>
        )}
        {error && <p className="detail-error">{error}</p>}

        {/* Plan d'aménagement mode */}
        {isPlanMode && (planZoneType || planZoneDetails.length > 0) && (
          <div className="summary-grid compact">
            {planZoneType && (
              <div className="info-card highlight">
                <span>Type de zone</span>
                <strong>{planZoneType}</strong>
              </div>
            )}
            {planZoneDetails.map(({ key, label, value }) => (
              <div key={key} className="info-card">
                <span>{label}</span>
                <strong>{value}</strong>
              </div>
            ))}
          </div>
        )}

        {/* Titre foncier API data */}
        {useTitreApi && titre && (
          <div className="summary-grid compact">
            {[
              ['Mappe', titre.mappe],
              ['Titre F', titre.titref],
              ['Nature', titre.nature],
              ['Numéro', titre.num],
              ['Indice', titre.indice],
              ['Complément', titre.complement],
              ['Type', titre.type],
              ['Consistance', titre.consistance],
              ['Bornes', titre.nbBornes],
              ['Surface calc.', titre.surfCalc != null ? `${formatNumber(titre.surfCalc)} m²` : null],
              ['Surface adoptée', titre.surfAdop != null ? `${formatNumber(titre.surfAdop)} m²` : null],
              ['Repérage', titre.reperage],
              ['Affaires', titre.nomAffaires],
              ['Secteur', titre.secteur],
            ]
              .filter(([, v]) => v != null && String(v).trim() !== '')
              .map(([label, value]) => (
                <div key={label} className="info-card">
                  <span>{label}</span>
                  <strong>{String(value)}</strong>
                </div>
              ))}
          </div>
        )}

        {/* Titre Foncier summary cards for DB / GIS / PostGIS features */}
        {!useTitreApi && titreCards.length > 0 && (
          <div className="summary-grid compact">
            {titreCards.map(({ label, value }) => (
              <div key={label} className="info-card highlight">
                <span>{label}</span>
                <strong>{value}</strong>
              </div>
            ))}
          </div>
        )}

        {/* Generic attributes */}
        {(!useTitreApi || !titre) && !isPlanMode && properties.length > 0 && (
          <div className="attributes-list compact">
            {properties.slice(0, 30).map(({ key, label, value }) => (
              <div key={key} className="attribute-row">
                <dt>{label}</dt>
                <dd>{value}</dd>
              </div>
            ))}
          </div>
        )}

        {/* Extra props when titre API is used */}
        {useTitreApi && titre && properties.length > 0 && (
          <details className="feature-extra-props">
            <summary>Autres attributs ({properties.length})</summary>
            <div className="attributes-list compact">
              {properties.slice(0, 20).map(({ key, label, value }) => (
                <div key={key} className="attribute-row">
                  <dt>{label}</dt>
                  <dd>{value}</dd>
                </div>
              ))}
            </div>
          </details>
        )}

        {!loading && !error && properties.length === 0 && !titre && !isPlanMode && (
          <p className="detail-empty">Aucun attribut disponible.</p>
        )}
      </div>
    </div>
  );
}

// ─── Main panel ───────────────────────────────────────────────────────────────
/**
 * layerGroups: Array<{ layer: { id, label, palette }, features: GeoJSON[] }>
 */
function FeatureDetailPanel({ layerGroups = [], dataMode, onClose }) {
  if (!layerGroups.length) return null;

  const totalFeatures = layerGroups.reduce((n, g) => n + g.features.length, 0);
  const totalLayers   = layerGroups.length;

  return (
    <aside className="detail-panel">
      <div className="detail-panel-accent" />

      <button type="button" className="close-btn" onClick={onClose} aria-label="Fermer">
        <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
          <path d="M18 6L6 18M6 6l12 12" />
        </svg>
      </button>

      <div className="detail-header">
        <div className="detail-badges">
          <span className="badge geometry">
            {totalFeatures} entité{totalFeatures > 1 ? 's' : ''}
          </span>
          <span className="badge layer">
            {totalLayers} couche{totalLayers > 1 ? 's' : ''}
          </span>
        </div>
        <h2>Détails de la sélection</h2>
        <p className="detail-subtitle">
          {layerGroups.map((g) => g.layer.label).join(' · ')}
        </p>
        <div className="selection-hint">
          <span>💡 <strong>Astuce :</strong> Maintenez <code>Ctrl</code> + <code>Clic</code> sur la carte pour sélectionner ou désélectionner plusieurs sous-zones.</span>
        </div>
      </div>

      <div className="feature-groups-container">
        {layerGroups.map((group) =>
          group.features.map((feature, idx) => (
            <FeatureSection
              key={`${group.layer.id}-${idx}`}
              feature={feature}
              layerLabel={group.layer.label}
              palette={group.layer.palette}
              dataMode={dataMode}
            />
          ))
        )}
      </div>
    </aside>
  );
}

export default FeatureDetailPanel;
