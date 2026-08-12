-- Étape 1 (déjà appliquée si layer_type existe) : type de couche
ALTER TABLE zones_cf ADD COLUMN IF NOT EXISTS layer_type VARCHAR(20);

UPDATE zones_cf SET layer_type = 'titre' WHERE secteur = 'Titres';
UPDATE zones_cf SET layer_type = 'zone' WHERE layer_type IS NULL;

CREATE INDEX IF NOT EXISTS idx_zones_cf_layer_type ON zones_cf (layer_type);
CREATE INDEX IF NOT EXISTS idx_zones_cf_secteur ON zones_cf (secteur);

-- Étape 2 (optionnelle, accélère les requêtes) : corriger secteur en base
-- L'application calcule déjà Gueliz/Menara à la volée si secteur = 'Titres'
-- UPDATE zones_cf z
-- SET secteur = sub.secteur
-- FROM (
--     SELECT DISTINCT ON (zt.id) zt.id, c.secteur
--     FROM zones_cf zt
--     JOIN zones_cf c ON c.layer_type = 'zone' AND ST_Intersects(zt.geom, c.geom)
--     WHERE zt.layer_type = 'titre'
--     ORDER BY zt.id, ST_Area(ST_Intersection(zt.geom, c.geom)) DESC
-- ) sub
-- WHERE z.id = sub.id AND sub.secteur IS NOT NULL;
