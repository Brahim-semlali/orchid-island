import { useCallback, useEffect, useRef, useState } from 'react';
import { searchTitres } from '../api/titreApi';

function highlight(text, query) {
  if (!text || !query) return text || '—';
  const escaped = query.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const parts = String(text).split(new RegExp(`(${escaped})`, 'gi'));
  return parts.map((part, i) =>
    part.toLowerCase() === query.toLowerCase()
      ? <mark key={i} className="search-highlight">{part}</mark>
      : part
  );
}

function TitreLabel({ result }) {
  const parts = [result.nature, result.num, result.indice, result.complement]
    .filter(Boolean).join('/');
  return <span>{parts || result.titref || result.mappe || '—'}</span>;
}

export default function TitreSearchPanel({ secteurs = [], onZoomTo, onSelectTitre }) {
  const [query, setQuery] = useState('');
  const [results, setResults] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [selectedSecteurs, setSelectedSecteurs] = useState([]);
  const debounceRef = useRef(null);
  const inputRef = useRef(null);

  const runSearch = useCallback(async (q, sects) => {
    const trimmed = q.trim();
    if (trimmed.length < 1) { setResults([]); setError(''); return; }
    setLoading(true);
    setError('');
    try {
      const data = await searchTitres({ q: trimmed, secteur: sects, limit: 50 });
      setResults(data);
      if (data.length === 0) setError('Aucun résultat trouvé.');
    } catch (err) {
      setError(err.message);
      setResults([]);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (debounceRef.current) clearTimeout(debounceRef.current);
    debounceRef.current = setTimeout(() => runSearch(query, selectedSecteurs), 350);
    return () => clearTimeout(debounceRef.current);
  }, [query, selectedSecteurs, runSearch]);

  const toggleSecteur = (s) =>
    setSelectedSecteurs((prev) =>
      prev.includes(s) ? prev.filter((x) => x !== s) : [...prev, s]
    );

  const handleZoom = (result) => {
    if (result.minLon != null && result.minLat != null) {
      onZoomTo?.({
        minLon: result.minLon, minLat: result.minLat,
        maxLon: result.maxLon, maxLat: result.maxLat,
      });
    }
  };

  return (
    <section className="filter-section titre-search-section">
      <h3>🔍 Recherche Titre Foncier</h3>

      <div className="titre-search-input-wrap">
        <svg className="titre-search-icon" width="15" height="15" viewBox="0 0 24 24"
          fill="none" stroke="currentColor" strokeWidth="2.5">
          <circle cx="11" cy="11" r="7" /><path d="M20 20l-3-3" />
        </svg>
        <input
          ref={inputRef}
          type="search"
          className="titre-search-input"
          placeholder="Mappe, Titre F, numéro, nature…"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
        />
        {query && (
          <button
            type="button"
            className="titre-search-clear"
            onClick={() => { setQuery(''); setResults([]); setError(''); inputRef.current?.focus(); }}
          >✕</button>
        )}
      </div>

      {secteurs.length > 0 && (
        <div className="titre-search-secteurs">
          {secteurs.map((s) => (
            <button
              key={s}
              type="button"
              className={`secteur-chip ${selectedSecteurs.includes(s) ? 'active' : ''}`}
              onClick={() => toggleSecteur(s)}
            >
              {s}
            </button>
          ))}
        </div>
      )}

      {loading && (
        <div className="titre-search-status">
          <span className="spinner small" /> Recherche…
        </div>
      )}

      {!loading && error && query.trim() && (
        <p className="titre-search-empty">{error}</p>
      )}

      {results.length > 0 && (
        <div className="titre-search-results">
          <p className="titre-search-count">
            {results.length}{results.length === 50 ? '+' : ''} résultat(s)
          </p>
          <ul className="titre-results-list">
            {results.map((r) => (
              <li key={r.id} className="titre-result-item">
                <div className="titre-result-main">
                  <span className="titre-result-label">
                    <TitreLabel result={r} />
                  </span>
                  <span className="titre-result-mappe">
                    {highlight(r.mappe, query.trim())}
                  </span>
                </div>
                <div className="titre-result-meta">
                  {r.titref && (
                    <span className="titre-chip titref">
                      {highlight(r.titref, query.trim())}
                    </span>
                  )}
                  {r.nature && (
                    <span className="titre-chip nature">
                      {highlight(r.nature, query.trim())}
                    </span>
                  )}
                  {r.secteur && r.secteur !== 'Autre' && (
                    <span className="titre-chip secteur">{r.secteur}</span>
                  )}
                </div>
                <div className="titre-result-actions">
                  {r.minLon != null && (
                    <button
                      type="button"
                      className="titre-action-btn zoom"
                      onClick={() => handleZoom(r)}
                      title="Zoomer sur ce titre"
                    >
                      🎯 Zoomer
                    </button>
                  )}
                  <button
                    type="button"
                    className="titre-action-btn detail"
                    onClick={() => onSelectTitre?.(r)}
                    title="Voir le détail"
                  >
                    📋 Détail
                  </button>
                </div>
              </li>
            ))}
          </ul>
        </div>
      )}
    </section>
  );
}
