import { useEffect, useState } from 'react';
import { fetchTitreById } from '../api/titreApi';

function formatNumber(value) {
  if (value == null) return '—';
  return new Intl.NumberFormat('fr-FR', { maximumFractionDigits: 2 }).format(value);
}

function formatTitreLabel(titre) {
  if (!titre) return '—';
  const parts = [titre.nature, titre.num, titre.indice, titre.complement].filter(Boolean);
  return parts.length > 0 ? parts.join('/') : titre.titref || titre.mappe || '—';
}

function ZoneDetailPanel({ titreId, onClose }) {
  const [titre, setTitre] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);

  useEffect(() => {
    if (!titreId) return;

    setLoading(true);
    setError(null);
    fetchTitreById(titreId)
      .then(setTitre)
      .catch((err) => setError(err.message))
      .finally(() => setLoading(false));
  }, [titreId]);

  if (!titreId) return null;

  return (
    <aside className="detail-panel">
      <button className="close-btn" onClick={onClose} aria-label="Fermer">×</button>

      {loading && <p className="parcel-status">Chargement...</p>}
      {error && <p className="parcel-status">{error}</p>}

      {titre && (
        <>
          <div className="detail-header">
            <span className="badge zone">{titre.secteur}</span>
            <span className="badge statut">Titre F</span>
            <h2>{formatTitreLabel(titre)}</h2>
            <p>{titre.titref || titre.mappe}</p>
          </div>

          <section className="detail-section">
            <h3>Informations</h3>
            <div className="summary-grid">
              <div><span>Mappe</span><strong>{titre.mappe || '—'}</strong></div>
              <div><span>Titre F</span><strong>{titre.titref || '—'}</strong></div>
              <div><span>Nature</span><strong>{titre.nature || '—'}</strong></div>
              <div><span>Numéro</span><strong>{titre.num ?? '—'}</strong></div>
              <div><span>Indice</span><strong>{titre.indice || '—'}</strong></div>
              <div><span>Complément</span><strong>{titre.complement || '—'}</strong></div>
              <div><span>Type</span><strong>{titre.type || '—'}</strong></div>
              <div><span>Consistance</span><strong>{titre.consistance || '—'}</strong></div>
              <div><span>Bornes</span><strong>{titre.nbBornes ?? '—'}</strong></div>
              <div><span>Surface calc.</span><strong>{formatNumber(titre.surfCalc)} m²</strong></div>
              <div><span>Surface adoptée</span><strong>{formatNumber(titre.surfAdop)} m²</strong></div>
              <div><span>Repérage</span><strong>{titre.reperage || '—'}</strong></div>
              <div><span>Affaires</span><strong>{titre.nomAffaires || '—'}</strong></div>
              <div><span>Secteur</span><strong>{titre.secteur || '—'}</strong></div>
            </div>
          </section>
        </>
      )}
    </aside>
  );
}

export default ZoneDetailPanel;
