import { useRef, useState } from 'react';
import TitreSearchPanel from './TitreSearchPanel';

function FilterSidebar({
  isOpenMobile,
  onCloseMobile,
  secteurs,
  filters,
  onFilterChange,
  titreStats,
  truncated,
  displayedCount,
  onImport,
  onPreview,
  importing,
  previewing,
  importMessage,
  importError,
  postgisTables,
  selectedPostgisTables,
  showPostgisPanel,
  onPostgisToggle,
  onPostgisOpen,
  onPostgisApply,
  postgisLoading,
  postgisError,
  dbForm,
  onDbFormChange,
  onDbConnect,
  onDbDisconnect,
  dbSession,
  dbConnecting,
  dbError,
  dbTables,
  selectedDbTables,
  onDbTableToggle,
  onDbApply,
  dbLoading,
  onLoadPlanAmenagement,
  planLayerName,
  visibleLayers,
  onToggleLayer,
  mapLayers,
  onZoomTo,
  onSelectTitre,
}) {
  const fileInputRef = useRef(null);
  const [replaceExisting, setReplaceExisting] = useState(true);
  const [selectedFiles, setSelectedFiles] = useState([]);
  const [previewMode, setPreviewMode] = useState(true);
  const [fileWarnings, setFileWarnings] = useState([]);
  const [showDbForm, setShowDbForm] = useState(true);
  const [showImportSection, setShowImportSection] = useState(true);

  const toggleSecteur = (secteur) => {
    const current = filters.secteur || [];
    const updated = current.includes(secteur)
      ? current.filter((item) => item !== secteur)
      : [...current, secteur];
    onFilterChange({ ...filters, secteur: updated });
  };

  const handleFileChange = (event) => {
    const files = Array.from(event.target.files || []);
    setSelectedFiles(files);

    const names = new Set(files.map((f) => f.name.toLowerCase()));
    const warnings = [];

    files.forEach((f) => {
      if (f.name.toLowerCase().endsWith('.tab')) {
        const base = f.name.replace(/\.[^.]+$/, '');
        const missing = [];
        if (!names.has(base.toLowerCase() + '.dat')) missing.push(base + '.DAT');
        if (!names.has(base.toLowerCase() + '.map')) missing.push(base + '.MAP');
        if (missing.length > 0) {
          warnings.push(`⚠️ ${f.name} — fichiers manquants : ${missing.join(', ')}`);
        }
      }
    });
    setFileWarnings(warnings);
  };

  const handleImportClick = () => {
    if (!selectedFiles || selectedFiles.length === 0) {
      fileInputRef.current?.click();
      return;
    }
    if (previewMode) {
      onPreview(selectedFiles);
    } else {
      onImport(selectedFiles, replaceExisting);
    }
  };

  return (
    <aside className={`sidebar ${isOpenMobile ? 'mobile-open' : ''}`}>
      <div className="sidebar-header">
        <div className="sidebar-logo">
          <div className="sidebar-logo-icon">🗺️</div>
          <div>
            <div className="logo-title-row">
              <h1>Orchid Island</h1>
              <span className="logo-badge">SIG Pro</span>
            </div>
            <p>Plateforme Cartographique · Marrakech</p>
          </div>
        </div>
        {onCloseMobile && (
          <button
            type="button"
            className="sidebar-mobile-close"
            onClick={onCloseMobile}
            title="Fermer le menu"
          >
            ✕
          </button>
        )}
      </div>

      {/* ─── 1. CONNEXION BASE DE DONNÉES ─── */}
      <section className="filter-section db-section">
        <button
          type="button"
          className={`section-trigger-btn ${(showDbForm || dbSession) ? 'active' : ''}`}
          onClick={() => setShowDbForm((prev) => !prev)}
        >
          <div className="section-trigger-title">
            <span className="icon-badge db-icon">🗄️</span>
            <div className="section-trigger-text">
              <strong>Connexion Base de Données</strong>
              <span className="filter-hint">
                {dbSession ? `Connecté à ${dbSession.database}` : 'PostgreSQL + PostGIS'}
              </span>
            </div>
          </div>
          <span className={`section-chevron ${(showDbForm || dbSession) ? 'open' : ''}`}>
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5">
              <polyline points="6 9 12 15 18 9" />
            </svg>
          </span>
        </button>

        {(showDbForm || dbSession) && (
          <div className="section-collapsible-body">
            {!dbSession ? (
              <div className="db-form">
                <p className="filter-hint">
                  Saisissez les identifiants de la base externe
                </p>
                <label className="db-field">
                  <span>Hôte</span>
                  <input
                    type="text"
                    placeholder="localhost"
                    value={dbForm.host}
                    onChange={(e) => onDbFormChange({ ...dbForm, host: e.target.value })}
                    disabled={dbConnecting}
                  />
                </label>
                <label className="db-field">
                  <span>Port</span>
                  <input
                    type="number"
                    placeholder="5432"
                    value={dbForm.port}
                    onChange={(e) => onDbFormChange({ ...dbForm, port: e.target.value })}
                    disabled={dbConnecting}
                  />
                </label>
                <label className="db-field">
                  <span>Base de données</span>
                  <input
                    type="text"
                    placeholder="gateone_immo_db"
                    value={dbForm.database}
                    onChange={(e) => onDbFormChange({ ...dbForm, database: e.target.value })}
                    disabled={dbConnecting}
                  />
                </label>
                <label className="db-field">
                  <span>Utilisateur</span>
                  <input
                    type="text"
                    placeholder="postgres"
                    value={dbForm.username}
                    onChange={(e) => onDbFormChange({ ...dbForm, username: e.target.value })}
                    disabled={dbConnecting}
                  />
                </label>
                <label className="db-field">
                  <span>Mot de passe</span>
                  <input
                    type="password"
                    placeholder="••••••"
                    value={dbForm.password}
                    onChange={(e) => onDbFormChange({ ...dbForm, password: e.target.value })}
                    disabled={dbConnecting}
                  />
                </label>
                <button
                  type="button"
                  className={`import-submit-btn ${dbConnecting ? 'is-loading' : ''}`}
                  onClick={onDbConnect}
                  disabled={dbConnecting || !dbForm.host || !dbForm.database}
                >
                  {dbConnecting ? (
                    <span className="btn-loading-content">
                      <span className="btn-spinner" />
                      <span>Connexion en cours...</span>
                    </span>
                  ) : (
                    <span>Se connecter</span>
                  )}
                </button>
                {dbError && <p className="import-error">{dbError}</p>}
              </div>
            ) : (
              <div className="db-connected">
                <div className="db-status">
                  <span className="db-status-dot" />
                  <div>
                    <strong>{dbSession.database}</strong>
                    <p className="filter-hint">{dbSession.host} · {dbTables.length} table(s) spatiale(s)</p>
                  </div>
                </div>
                <button type="button" className="postgis-toggle-btn" onClick={onDbDisconnect}>
                  Déconnecter
                </button>

                {dbTables.length > 0 && (
                  <div className="postgis-table-list">
                    {dbTables.map((table) => (
                      <label key={table} className="filter-item postgis-item">
                        <input
                          type="checkbox"
                          checked={selectedDbTables.includes(table)}
                          onChange={() => onDbTableToggle(table)}
                        />
                        <span>{table}</span>
                      </label>
                    ))}
                  </div>
                )}

                <button
                  type="button"
                  className={`import-submit-btn ${dbLoading ? 'is-loading' : ''}`}
                  onClick={onDbApply}
                  disabled={dbLoading || selectedDbTables.length === 0}
                >
                  {dbLoading ? (
                    <span className="btn-loading-content">
                      <span className="btn-spinner" />
                      <span>Chargement des données...</span>
                    </span>
                  ) : (
                    <span>Afficher sur la carte</span>
                  )}
                </button>
              </div>
            )}
          </div>
        )}
      </section>

      {/* ─── 2. IMPORT FICHIERS SIG ─── */}
      <section className="filter-section import-section">
        <button
          type="button"
          className={`section-trigger-btn ${showImportSection ? 'active' : ''}`}
          onClick={() => setShowImportSection((prev) => !prev)}
        >
          <div className="section-trigger-title">
            <span className="icon-badge sig-icon">📁</span>
            <div className="section-trigger-text">
              <strong>Import Fichiers SIG</strong>
              <span className="filter-hint">Shapefile, GeoJSON, TAB, DXF, KML...</span>
            </div>
          </div>
          <span className={`section-chevron ${showImportSection ? 'open' : ''}`}>
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5">
              <polyline points="6 9 12 15 18 9" />
            </svg>
          </span>
        </button>

        {showImportSection && (
          <div className="section-collapsible-body">
            <p className="filter-hint">
              GeoJSON · Shapefile (.shp) · DXF · KML/KMZ · GeoPackage · TAB
            </p>
            <input
              ref={fileInputRef}
              type="file"
              accept=".geojson,.json,.zip,.shp,.tab,.dat,.map,.id,.ind,.dxf,.kml,.kmz,.gpkg,.gml,.gpx,.csv"
              onChange={handleFileChange}
              multiple
              hidden
            />
            <button
              type="button"
              className="import-select-btn"
              onClick={() => fileInputRef.current?.click()}
              disabled={importing || previewing}
            >
              Choisir un fichier
            </button>
            {selectedFiles && selectedFiles.length > 0 && (
              <div className="import-filenames">
                {selectedFiles.map((f) => (
                  <p key={f.name + f.size} className="import-filename">{f.name}</p>
                ))}
              </div>
            )}
            {fileWarnings.length > 0 && (
              <div className="import-warnings">
                {fileWarnings.map((w, i) => (
                  <p key={i} className="import-warning">{w}</p>
                ))}
              </div>
            )}
            <label className="filter-item import-option">
              <input
                type="checkbox"
                checked={previewMode}
                onChange={(e) => setPreviewMode(e.target.checked)}
                disabled={importing || previewing}
              />
              Aperçu direct sur la carte
            </label>
            <button
              type="button"
              className={`import-submit-btn ${(importing || previewing) ? 'is-loading' : ''}`}
              onClick={handleImportClick}
              disabled={(importing || previewing) || !(selectedFiles && selectedFiles.length > 0)}
            >
              {previewing ? (
                <span className="btn-loading-content">
                  <span className="btn-spinner" />
                  <span>Aperçu en cours...</span>
                </span>
              ) : importing ? (
                <span className="btn-loading-content">
                  <span className="btn-spinner" />
                  <span>Import en cours...</span>
                </span>
              ) : previewMode ? (
                <span>Afficher sur la carte</span>
              ) : (
                <span>Importer en base</span>
              )}
            </button>
            {importMessage && <p className="import-success">{importMessage}</p>}
            {importError && <p className="import-error">{importError}</p>}
          </div>
        )}
      </section>

      {/* ─── 3. POSTGIS LOCAL ─── */}
      <section className="filter-section postgis-section">
        <button
          type="button"
          className={`section-trigger-btn ${showPostgisPanel ? 'active' : ''}`}
          onClick={onPostgisOpen}
        >
          <div className="section-trigger-title">
            <span className="icon-badge postgis-icon">⚡</span>
            <div className="section-trigger-text">
              <strong>PostGIS Local</strong>
              <span className="filter-hint">Tables de la base backend</span>
            </div>
          </div>
          <span className={`section-chevron ${showPostgisPanel ? 'open' : ''}`}>
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5">
              <polyline points="6 9 12 15 18 9" />
            </svg>
          </span>
        </button>

        {showPostgisPanel && (
          <div className="section-collapsible-body">
            <p className="filter-hint">
              Tables configurées dans le backend
            </p>

            {postgisLoading && <p className="import-success">Chargement des tables...</p>}
            {postgisError && <p className="import-error">{postgisError}</p>}

            {postgisTables.length > 0 && (
              <div className="postgis-table-list">
                {postgisTables.map((table) => (
                  <label key={table} className="filter-item postgis-item">
                    <input
                      type="checkbox"
                      checked={selectedPostgisTables.includes(table)}
                      onChange={() => onPostgisToggle(table)}
                    />
                    <span>{table}</span>
                  </label>
                ))}
              </div>
            )}

            <button
              type="button"
              className={`import-submit-btn ${postgisLoading ? 'is-loading' : ''}`}
              onClick={onPostgisApply}
              disabled={postgisLoading || selectedPostgisTables.length === 0}
            >
              {postgisLoading ? (
                <span className="btn-loading-content">
                  <span className="btn-spinner" />
                  <span>Chargement PostGIS...</span>
                </span>
              ) : (
                <span>Afficher la sélection</span>
              )}
            </button>
          </div>
        )}
      </section>

      {/* ─── 4. COUCHES ACTIVES ─── */}
      <section className="filter-section">
        <div className="section-title-bar">
          <span className="icon-badge layers-icon">🗺️</span>
          <h3>Couches actives</h3>
        </div>

        {(!mapLayers || mapLayers.length === 0) ? (
          <p className="filter-hint">Aucune couche chargée — importez un fichier ou connectez une base.</p>
        ) : (
          <div className="layer-toggle-list">
            {mapLayers.map((layer) => (
              <div key={layer.id} className="layer-toggle-row">
                <button
                  type="button"
                  className={`layer-eye-btn ${visibleLayers[layer.id] ? 'active' : 'hidden'}`}
                  onClick={() => onToggleLayer(layer.id)}
                  title={visibleLayers[layer.id] ? 'Masquer' : 'Afficher'}
                >
                  {visibleLayers[layer.id] ? '👁' : '👁‍🗨'}
                </button>
                <span
                  className="layer-swatch-dot"
                  style={{ background: layer.palette.fill, borderColor: layer.palette.stroke }}
                />
                <div className="layer-toggle-info">
                  <strong>{layer.label}</strong>
                  <span className="filter-hint">{(layer.data?.features?.length || 0).toLocaleString('fr-FR')} entité(s)</span>
                </div>
              </div>
            ))}
          </div>
        )}

        <button
          type="button"
          className="import-submit-btn secondary-plan-btn"
          onClick={onLoadPlanAmenagement}
        >
          Afficher le plan d'aménagement
        </button>
        <p className="filter-hint">Couche GeoServer : {planLayerName}</p>
        <p className="filter-hint">Cliquez sur une zone pour voir son type (Villa, R+4, équipement…)</p>
      </section>

      {/* ─── 5. SECTEUR ─── */}
      <section className="filter-section">
        <div className="section-title-bar">
          <span className="icon-badge sector-icon">📍</span>
          <h3>Secteurs</h3>
        </div>
        <p className="filter-hint">
          {(filters.secteur || []).length === 0
            ? 'Tous les secteurs affichés'
            : `${(filters.secteur || []).length} secteur(s) sélectionné(s)`}
        </p>
        {secteurs.map((secteur) => (
          <label key={secteur} className="filter-item">
            <input
              type="checkbox"
              checked={(filters.secteur || []).includes(secteur)}
              onChange={() => toggleSecteur(secteur)}
            />
            {secteur}
          </label>
        ))}
      </section>

      {truncated && (
        <p className="truncated-hint">Limite d&apos;affichage — zoomez pour voir plus de détails</p>
      )}

      <TitreSearchPanel
        secteurs={secteurs}
        onZoomTo={onZoomTo}
        onSelectTitre={onSelectTitre}
      />
    </aside>
  );
}

export default FilterSidebar;
