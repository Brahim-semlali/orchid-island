package com.example.orchidbackend.service;

import com.example.orchidbackend.dto.TitreDetailDto;
import com.example.orchidbackend.dto.TitreSearchResultDto;
import com.example.orchidbackend.dto.TitreStatsDto;
import com.example.orchidbackend.exception.ResourceNotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TitreImportService {

    private static final int MAX_FEATURES = 8000;
    private static final Set<String> ALL_SECTEURS = Set.of("Gueliz", "Menara", "Syba");

    private final ObjectMapper objectMapper;

    @PersistenceContext
    private EntityManager entityManager;

    private volatile Long cachedTotal;

    public Map<String, Object> findGeoJson(
            List<String> secteurs,
            String q,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat,
            Integer zoom
    ) {
        if (!tableExists("titres_import") || !hasBbox(minLon, minLat, maxLon, maxLat)) {
            return emptyCollection(false);
        }

        try {
            List<Object[]> rows = findRows(secteurs, q, minLon, minLat, maxLon, maxLat, zoom);
            List<Map<String, Object>> features = rows.stream().map(this::toFeature).toList();

            Map<String, Object> response = new HashMap<>();
            response.put("type", "FeatureCollection");
            response.put("features", features);
            response.put("truncated", rows.size() >= MAX_FEATURES);
            return response;
        } catch (Exception e) {
            return emptyCollection(false);
        }
    }

    public TitreStatsDto getStats(
            List<String> secteurs,
            String q,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat
    ) {
        if (!tableExists("titres_import")) {
            return TitreStatsDto.builder()
                    .total(0L)
                    .visible(0L)
                    .truncated(false)
                    .build();
        }

        try {
            long total = getTotalCount();
            long visible = hasBbox(minLon, minLat, maxLon, maxLat)
                    ? countVisibleFast(secteurs, q, minLon, minLat, maxLon, maxLat)
                    : 0;

            return TitreStatsDto.builder()
                    .total(total)
                    .visible(visible)
                    .truncated(visible >= MAX_FEATURES)
                    .build();
        } catch (Exception e) {
            return TitreStatsDto.builder()
                    .total(0L)
                    .visible(0L)
                    .truncated(false)
                    .build();
        }
    }

    public TitreDetailDto findById(Long id) {
        if (!tableExists("titres_import")) {
            throw new ResourceNotFoundException("Titre introuvable: " + id);
        }
        Object[] row = findRowById(id);
        if (row == null) {
            throw new ResourceNotFoundException("Titre introuvable: " + id);
        }
        return toDetail(row);
    }

    public List<String> findSecteurs() {
        return List.of("Gueliz", "Menara", "Syba");
    }

    @SuppressWarnings("unchecked")
    public List<TitreSearchResultDto> searchTitres(String q, List<String> secteurs, int limit) {
        if (!tableExists("titres_import")) {
            return List.of();
        }

        String normalized = normalizeQuery(q);
        if (normalized == null || normalized.length() < 1) {
            return List.of();
        }

        try {
            String sql =
                    "SELECT t.id, t.mappe, t.titref, t.nature, t.num, t.indice, "
                    + secteurCaseSql()
                    + ", ST_XMin(ST_Envelope(ST_Transform(t.geom, 4326))) AS min_lon"
                    + ", ST_YMin(ST_Envelope(ST_Transform(t.geom, 4326))) AS min_lat"
                    + ", ST_XMax(ST_Envelope(ST_Transform(t.geom, 4326))) AS max_lon"
                    + ", ST_YMax(ST_Envelope(ST_Transform(t.geom, 4326))) AS max_lat"
                    + " FROM titres_import t"
                    + " WHERE t.geom IS NOT NULL"
                    + " AND (t.mappe ILIKE :q OR t.titref ILIKE :q OR t.nature ILIKE :q"
                    + "      OR t.indice ILIKE :q OR CAST(t.num AS TEXT) ILIKE :q)";

            StringBuilder sqlBuilder = new StringBuilder(sql);
            Map<String, Object> params = new HashMap<>();
            params.put("q", "%" + normalized + "%");
            appendSecteurFilter(sqlBuilder, secteurs);
            sqlBuilder.append(" ORDER BY t.mappe, t.num LIMIT ").append(Math.min(limit, 200));

            Query query = entityManager.createNativeQuery(sqlBuilder.toString());
            params.forEach(query::setParameter);

            List<Object[]> rows = query.getResultList();
            return rows.stream().map(row -> new TitreSearchResultDto(
                    row[0] != null ? ((Number) row[0]).longValue() : null,
                    (String) row[1],
                    (String) row[2],
                    (String) row[3],
                    row[4] != null ? ((Number) row[4]).intValue() : null,
                    (String) row[5],
                    (String) row[6],
                    toSafeDouble(row[7]),
                    toSafeDouble(row[8]),
                    toSafeDouble(row[9]),
                    toSafeDouble(row[10])
            )).toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    private boolean tableExists(String tableName) {
        try {
            Number count = (Number) entityManager.createNativeQuery(
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_name = :tableName"
            ).setParameter("tableName", tableName).getSingleResult();
            return count != null && count.longValue() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    private Double toSafeDouble(Object value) {
        if (value == null) return null;
        double d = value instanceof Number n ? n.doubleValue() : Double.parseDouble(value.toString());
        return (Double.isNaN(d) || Double.isInfinite(d)) ? null : d;
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> findRows(
            List<String> secteurs,
            String q,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat,
            Integer zoom
    ) {
        double tolerance = computeTolerance(minLon, minLat, maxLon, maxLat, zoom);

        StringBuilder sql = new StringBuilder("""
        SELECT t.id,
               t.mappe,
               t.titref,
               t.nature,
               t.num,
               t.surf_calc,
               ST_AsGeoJSON(ST_Transform(ST_SimplifyPreserveTopology(t.geom, :tolerance), 4326)) AS geometry
        FROM titres_import t
        WHERE t.geom IS NOT NULL
          AND t.geom && ST_Transform(
              ST_MakeEnvelope(:minLon, :minLat, :maxLon, :maxLat, 4326),
              26191
          )
          AND ST_Intersects(
              t.geom,
              ST_Transform(
                  ST_MakeEnvelope(:minLon, :minLat, :maxLon, :maxLat, 4326),
                  26191
              )
          )
        """);

        Map<String, Object> params = new HashMap<>();
        params.put("minLon", minLon);
        params.put("minLat", minLat);
        params.put("maxLon", maxLon);
        params.put("maxLat", maxLat);
        params.put("tolerance", tolerance);

        appendSearch(sql, params, q);
        appendSecteurFilter(sql, secteurs);
        sql.append(" ORDER BY t.mappe, t.num LIMIT ").append(MAX_FEATURES);

        Query query = entityManager.createNativeQuery(sql.toString());
        params.forEach(query::setParameter);
        return query.getResultList();
    }

    private Object[] findRowById(Long id) {
        Query query = entityManager.createNativeQuery("""
                SELECT t.id,
                       t.mappe,
                       t.nature,
                       t.num,
                       t.indice,
                       t.complement,
                       t.type,
                       t.nb_bornes,
                       t.surf_calc,
                       t.surf_adop,
                       t.consistance,
                       t.titref,
                       t.graphic_determination,
                       t.reperage,
                       t.nom_affaires,
                """ + secteurCaseSql() + """
                FROM titres_import t
                WHERE t.id = :id
                """);
        query.setParameter("id", id);
        @SuppressWarnings("unchecked")
        List<Object[]> results = query.getResultList();
        return results.isEmpty() ? null : results.get(0);
    }

    public void resetTotalCache() {
        cachedTotal = null;
    }

    public long countTitres() {
        return countAll();
    }

    private long getTotalCount() {
        if (cachedTotal == null) {
            cachedTotal = countAll();
        }
        return cachedTotal;
    }

    private long countAll() {
        if (!tableExists("titres_import")) return 0L;
        return ((Number) entityManager.createNativeQuery(
                "SELECT COUNT(*) FROM titres_import WHERE geom IS NOT NULL"
        ).getSingleResult()).longValue();
    }

    private long countVisibleFast(
            List<String> secteurs,
            String q,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*)
                FROM titres_import t
                WHERE t.geom IS NOT NULL
                  AND t.geom && ST_Transform(
                      ST_MakeEnvelope(:minLon, :minLat, :maxLon, :maxLat, 4326),
                      26191
                  )
                  AND ST_Intersects(
                      t.geom,
                      ST_Transform(
                          ST_MakeEnvelope(:minLon, :minLat, :maxLon, :maxLat, 4326),
                          26191
                      )
                  )
                """);

        Map<String, Object> params = new HashMap<>();
        params.put("minLon", minLon);
        params.put("minLat", minLat);
        params.put("maxLon", maxLon);
        params.put("maxLat", maxLat);

        appendSearch(sql, params, q);
        appendSecteurFilter(sql, secteurs);

        Query query = entityManager.createNativeQuery(sql.toString());
        params.forEach(query::setParameter);
        return ((Number) query.getSingleResult()).longValue();
    }

    private String secteurCaseSql() {
        boolean guelizExists = tableExists("ressort_c_f_gueliz_import");
        boolean menaraExists = tableExists("ressort_c_f_menara_import");
        boolean sybaExists = tableExists("ressort_c_f_syba_import");

        StringBuilder sb = new StringBuilder("CASE ");
        if (guelizExists) {
            sb.append("WHEN EXISTS (SELECT 1 FROM ressort_c_f_gueliz_import r WHERE ST_Intersects(t.geom, r.geom)) THEN 'Gueliz' ");
        }
        if (menaraExists) {
            sb.append("WHEN EXISTS (SELECT 1 FROM ressort_c_f_menara_import r WHERE ST_Intersects(t.geom, r.geom)) THEN 'Menara' ");
        }
        if (sybaExists) {
            sb.append("WHEN EXISTS (SELECT 1 FROM ressort_c_f_syba_import r WHERE ST_Intersects(t.geom, r.geom)) THEN 'Syba' ");
        }
        sb.append("ELSE 'Autre' END AS secteur");
        return sb.toString();
    }

    private void appendSearch(StringBuilder sql, Map<String, Object> params, String q) {
        String normalized = normalizeQuery(q);
        if (normalized == null) {
            return;
        }
        sql.append("""
                 AND (
                     t.mappe ILIKE :q
                     OR t.titref ILIKE :q
                     OR CAST(t.num AS TEXT) ILIKE :q
                     OR t.nature ILIKE :q
                 )
                """);
        params.put("q", "%" + normalized + "%");
    }

    private void appendSecteurFilter(StringBuilder sql, List<String> secteurs) {
        if (!shouldApplySecteurFilter(secteurs)) {
            return;
        }

        List<String> conditions = new java.util.ArrayList<>();
        if (secteurs.contains("Gueliz") && tableExists("ressort_c_f_gueliz_import")) {
            conditions.add("""
                    EXISTS (SELECT 1 FROM ressort_c_f_gueliz_import r WHERE ST_Intersects(t.geom, r.geom))
                    """);
        }
        if (secteurs.contains("Menara") && tableExists("ressort_c_f_menara_import")) {
            conditions.add("""
                    EXISTS (SELECT 1 FROM ressort_c_f_menara_import r WHERE ST_Intersects(t.geom, r.geom))
                    """);
        }
        if (secteurs.contains("Syba") && tableExists("ressort_c_f_syba_import")) {
            conditions.add("""
                    EXISTS (SELECT 1 FROM ressort_c_f_syba_import r WHERE ST_Intersects(t.geom, r.geom))
                    """);
        }
        if (!conditions.isEmpty()) {
            sql.append(" AND (").append(String.join(" OR ", conditions)).append(")");
        }
    }

    private boolean shouldApplySecteurFilter(List<String> secteurs) {
        if (secteurs == null || secteurs.isEmpty()) {
            return false;
        }
        return !(secteurs.size() >= ALL_SECTEURS.size() && ALL_SECTEURS.containsAll(secteurs));
    }

    private Map<String, Object> toFeature(Object[] row) {
        Map<String, Object> properties = new HashMap<>();
        properties.put("id", row[0]);
        properties.put("mappe", row[1]);
        properties.put("titref", row[2]);
        properties.put("nature", row[3]);
        properties.put("num", row[4]);
        properties.put("surfCalc", row[5]);
        properties.put("layerType", "titre");

        return Map.of(
                "type", "Feature",
                "id", row[0],
                "properties", properties,
                "geometry", parseGeometry(row[6])
        );
    }

    private TitreDetailDto toDetail(Object[] row) {
        return new TitreDetailDto(
                ((Number) row[0]).longValue(),
                (String) row[1],
                (String) row[2],
                row[3] != null ? ((Number) row[3]).intValue() : null,
                (String) row[4],
                (String) row[5],
                (String) row[6],
                row[7] != null ? ((Number) row[7]).intValue() : null,
                toDouble(row[8]),
                toDouble(row[9]),
                (String) row[10],
                (String) row[11],
                (String) row[12],
                (String) row[13],
                (String) row[14],
                (String) row[15]
        );
    }

    private JsonNode parseGeometry(Object geometry) {
        try {
            return objectMapper.readTree(geometry.toString());
        } catch (Exception ex) {
            throw new IllegalStateException("Impossible de lire la géométrie GeoJSON", ex);
        }
    }

    private Map<String, Object> emptyCollection(boolean truncated) {
        return Map.of(
                "type", "FeatureCollection",
                "features", List.of(),
                "truncated", truncated
        );
    }

    private Double toDouble(Object value) {
        if (value == null) {
            return null;
        }
        double d;
        if (value instanceof Number number) {
            d = number.doubleValue();
        } else {
            d = Double.parseDouble(value.toString());
        }
        return (Double.isNaN(d) || Double.isInfinite(d)) ? null : d;
    }

    private String normalizeQuery(String q) {
        if (q == null) {
            return null;
        }
        String trimmed = q.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private boolean hasBbox(Double minLon, Double minLat, Double maxLon, Double maxLat) {
        return minLon != null && minLat != null && maxLon != null && maxLat != null;
    }

    private double computeTolerance(
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat,
            Integer zoom
    ) {
        double span = Math.max(Math.abs(maxLon - minLon), Math.abs(maxLat - minLat));
        if (zoom != null && zoom >= 15) {
            return 2;
        }
        if (zoom != null && zoom >= 13) {
            return 10;
        }
        if (zoom != null && zoom >= 11) {
            return 50;
        }
        return Math.max(100, span * 800);
    }
}
