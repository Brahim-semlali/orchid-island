-- Index spatial pour chargement viewport (167k titres)
CREATE INDEX IF NOT EXISTS idx_titres_import_geom ON titres_import USING GIST (geom);
CREATE INDEX IF NOT EXISTS idx_ressort_gueliz_geom ON ressort_c_f_gueliz_import USING GIST (geom);
CREATE INDEX IF NOT EXISTS idx_ressort_menara_geom ON ressort_c_f_menara_import USING GIST (geom);
CREATE INDEX IF NOT EXISTS idx_ressort_syba_geom ON ressort_c_f_syba_import USING GIST (geom);
