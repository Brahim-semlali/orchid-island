package com.example.orchidbackend.service;

import com.example.orchidbackend.dto.ZoneDetailDto;
import com.example.orchidbackend.dto.ZoneStatsDto;
import com.example.orchidbackend.dto.ZoneSummaryDto;
import com.example.orchidbackend.exception.ResourceNotFoundException;
import com.example.orchidbackend.repository.ZoneCfRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ZoneService {

    private static final int MAX_CADASTRAL_FEATURES = 500;
    private static final int MAX_TITRE_FEATURES = 8000;

    private final ZoneCfRepository zoneCfRepository;
    private final ObjectMapper objectMapper;

    @PersistenceContext
    private EntityManager entityManager;

    public List<ZoneSummaryDto> findAll(List<String> secteurs, String q) {
        return findCadastralRows(secteurs, q).stream()
                .map(row -> ZoneSummaryDto.builder()
                        .id(toInteger(row[0]))
                        .codeZone((String) row[1])
                        .secteur((String) row[2])
                        .layerType((String) row[3])
                        .shapeLeng(toBigDecimal(row[4]))
                        .shapeArea(toBigDecimal(row[5]))
                        .build())
                .toList();
    }

    public Map<String, Object> findGeoJson(
            List<String> secteurs,
            String q,
            String layerType,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat,
            Integer zoom
    ) {
        if ("titre".equalsIgnoreCase(layerType)) {
            if (!hasBbox(minLon, minLat, maxLon, maxLat)) {
                return emptyFeatureCollection(false);
            }
            return buildFeatureCollection(
                    findTitreRows(secteurs, q, minLon, minLat, maxLon, maxLat, zoom),
                    MAX_TITRE_FEATURES
            );
        }

        return buildFeatureCollection(
                findCadastralRows(secteurs, q),
                MAX_CADASTRAL_FEATURES
        );
    }

    public ZoneDetailDto findById(Integer id) {
        Object[] row = findGeoJsonRowById(id);
        if (row == null) {
            throw new ResourceNotFoundException("Zone introuvable avec l'id: " + id);
        }
        return toDetail(row);
    }

    public ZoneStatsDto getStats(
            List<String> secteurs,
            String q,
            String layerType,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat
    ) {
        long cadastral = countCadastralRows(secteurs, q);
        long titres = hasBbox(minLon, minLat, maxLon, maxLat)
                ? countTitreRows(secteurs, q, minLon, minLat, maxLon, maxLat)
                : 0;

        if ("titre".equalsIgnoreCase(layerType)) {
            return ZoneStatsDto.builder()
                    .total(titres).cadastral(cadastral).titres(titres)
                    .totalInDatabase(countAllInDatabase()).build();
        }
        if ("zone".equalsIgnoreCase(layerType)) {
            return ZoneStatsDto.builder()
                    .total(cadastral).cadastral(cadastral).titres(titres)
                    .totalInDatabase(countAllInDatabase()).build();
        }

        return ZoneStatsDto.builder()
                .total(cadastral + titres)
                .cadastral(cadastral)
                .titres(titres)
                .totalInDatabase(countAllInDatabase())
                .build();
    }

    private long countAllInDatabase() {
        return ((Number) entityManager.createNativeQuery(
                "SELECT COUNT(*) FROM zones_cf WHERE geom IS NOT NULL"
        ).getSingleResult()).longValue();
    }

    public List<String> findSecteurs() {
        return zoneCfRepository.findDistinctSecteurs();
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> findCadastralRows(List<String> secteurs, String q) {
        StringBuilder sql = new StringBuilder("""
                SELECT z.id,
                       z.code_zone,
                       z.secteur,
                       z.layer_type,
                       z.shape_leng,
                       z.shape_area,
                       ST_AsGeoJSON(ST_Transform(z.geom, 4326)) AS geometry
                FROM zones_cf z
                WHERE z.geom IS NOT NULL
                  AND z.layer_type = 'zone'
                """);

        Map<String, Object> params = new HashMap<>();
        appendSearchFilter(sql, params, q);
        appendSecteurFilter(sql, params, secteurs, false);
        sql.append(" ORDER BY z.code_zone LIMIT ").append(MAX_CADASTRAL_FEATURES);

        Query query = entityManager.createNativeQuery(sql.toString());
        params.forEach(query::setParameter);
        return query.getResultList();
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> findTitreRows(
            List<String> secteurs,
            String q,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat,
            Integer zoom
    ) {
        double tolerance = computeSimplifyTolerance(minLon, minLat, maxLon, maxLat, zoom);

        StringBuilder sql = new StringBuilder("""
                SELECT z.id,
                       z.code_zone,
                       CASE
                           WHEN EXISTS (
                               SELECT 1 FROM ressort_c_f_gueliz_import r
                               WHERE ST_Intersects(z.geom, r.geom)
                           ) THEN 'Gueliz'
                           WHEN EXISTS (
                               SELECT 1 FROM ressort_c_f_menara_import r
                               WHERE ST_Intersects(z.geom, r.geom)
                           ) THEN 'Menara'
                           WHEN EXISTS (
                               SELECT 1 FROM ressort_c_f_syba_import r
                               WHERE ST_Intersects(z.geom, r.geom)
                           ) THEN 'Syba'
                           ELSE COALESCE(z.secteur, 'Autre')
                       END AS secteur,
                       z.layer_type,
                       z.shape_leng,
                       z.shape_area,
                       ST_AsGeoJSON(ST_Transform(ST_SimplifyPreserveTopology(z.geom, :tolerance), 4326)) AS geometry
                FROM zones_cf z
                WHERE z.geom IS NOT NULL
                  AND z.layer_type = 'titre'
                  AND z.geom && ST_Transform(
                      ST_MakeEnvelope(:minLon, :minLat, :maxLon, :maxLat, 4326),
                      26191
                  )
                  AND ST_Intersects(
                      z.geom,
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

        appendSearchFilter(sql, params, q);
        appendSecteurFilter(sql, params, secteurs, true);
        sql.append(" ORDER BY z.code_zone LIMIT ").append(MAX_TITRE_FEATURES);

        Query query = entityManager.createNativeQuery(sql.toString());
        params.forEach(query::setParameter);
        return query.getResultList();
    }

    private Object[] findGeoJsonRowById(Integer id) {
        Query query = entityManager.createNativeQuery("""
                SELECT z.id,
                       z.code_zone,
                       CASE
                           WHEN EXISTS (
                               SELECT 1 FROM ressort_c_f_gueliz_import r
                               WHERE ST_Intersects(z.geom, r.geom)
                           ) THEN 'Gueliz'
                           WHEN EXISTS (
                               SELECT 1 FROM ressort_c_f_menara_import r
                               WHERE ST_Intersects(z.geom, r.geom)
                           ) THEN 'Menara'
                           WHEN EXISTS (
                               SELECT 1 FROM ressort_c_f_syba_import r
                               WHERE ST_Intersects(z.geom, r.geom)
                           ) THEN 'Syba'
                           ELSE COALESCE(z.secteur, 'Autre')
                       END AS secteur,
                       z.layer_type,
                       z.shape_leng,
                       z.shape_area,
                       ST_AsGeoJSON(ST_Transform(z.geom, 4326)) AS geometry
                FROM zones_cf z
                WHERE z.id = :id
                """);
        query.setParameter("id", id);

        @SuppressWarnings("unchecked")
        List<Object[]> results = query.getResultList();
        return results.isEmpty() ? null : results.get(0);
    }

    private long countCadastralRows(List<String> secteurs, String q) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*)
                FROM zones_cf z
                WHERE z.geom IS NOT NULL
                  AND z.layer_type = 'zone'
                """);

        Map<String, Object> params = new HashMap<>();
        appendSearchFilter(sql, params, q);
        appendSecteurFilter(sql, params, secteurs, false);

        Query query = entityManager.createNativeQuery(sql.toString());
        params.forEach(query::setParameter);
        return ((Number) query.getSingleResult()).longValue();
    }

    private long countTitreRows(
            List<String> secteurs,
            String q,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*)
                FROM zones_cf z
                WHERE z.geom IS NOT NULL
                  AND z.layer_type = 'titre'
                  AND z.geom && ST_Transform(
                      ST_MakeEnvelope(:minLon, :minLat, :maxLon, :maxLat, 4326),
                      26191
                  )
                  AND ST_Intersects(
                      z.geom,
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

        appendSearchFilter(sql, params, q);
        appendSecteurFilter(sql, params, secteurs, true);

        Query query = entityManager.createNativeQuery(sql.toString());
        params.forEach(query::setParameter);
        return ((Number) query.getSingleResult()).longValue();
    }

    private void appendSearchFilter(StringBuilder sql, Map<String, Object> params, String q) {
        String normalized = normalizeQuery(q);
        if (normalized == null) {
            return;
        }
        sql.append(" AND (z.code_zone ILIKE :q OR z.secteur ILIKE :q)");
        params.put("q", "%" + normalized + "%");
    }

    private void appendSecteurFilter(StringBuilder sql, Map<String, Object> params, List<String> secteurs, boolean computeIntersects) {
        if (!shouldApplySecteurFilter(secteurs)) {
            return;
        }

        if (!computeIntersects) {
            sql.append(" AND z.secteur IN (:secteurs)");
            params.put("secteurs", secteurs);
            return;
        }

        List<String> conditions = new java.util.ArrayList<>();
        if (secteurs.contains("Gueliz")) {
            conditions.add("EXISTS (SELECT 1 FROM ressort_c_f_gueliz_import r WHERE ST_Intersects(z.geom, r.geom))");
        }
        if (secteurs.contains("Menara")) {
            conditions.add("EXISTS (SELECT 1 FROM ressort_c_f_menara_import r WHERE ST_Intersects(z.geom, r.geom))");
        }
        if (secteurs.contains("Syba")) {
            conditions.add("EXISTS (SELECT 1 FROM ressort_c_f_syba_import r WHERE ST_Intersects(z.geom, r.geom))");
        }
        if (!conditions.isEmpty()) {
            sql.append(" AND (").append(String.join(" OR ", conditions)).append(")");
        }
    }

    private boolean shouldApplySecteurFilter(List<String> secteurs) {
        if (secteurs == null || secteurs.isEmpty()) {
            return false;
        }
        return !(secteurs.size() >= 3 && secteurs.containsAll(List.of("Gueliz", "Menara", "Syba")));
    }

    private Map<String, Object> buildFeatureCollection(List<Object[]> rows, int featureLimit) {
        List<Map<String, Object>> features = rows.stream().map(this::toFeature).toList();
        Map<String, Object> response = new HashMap<>();
        response.put("type", "FeatureCollection");
        response.put("features", features);
        response.put("truncated", rows.size() >= featureLimit);
        return response;
    }

    private Map<String, Object> toFeature(Object[] row) {
        Map<String, Object> properties = new HashMap<>();
        properties.put("id", row[0]);
        properties.put("codeZone", row[1]);
        properties.put("secteur", row[2]);
        properties.put("layerType", row[3]);
        properties.put("shapeLeng", row[4]);
        properties.put("shapeArea", row[5]);

        return Map.of(
                "type", "Feature",
                "id", row[0],
                "properties", properties,
                "geometry", parseGeometry(row[6])
        );
    }

    private ZoneDetailDto toDetail(Object[] row) {
        return new ZoneDetailDto(
                toInteger(row[0]),
                (String) row[1],
                (String) row[2],
                (String) row[3],
                toBigDecimal(row[4]),
                toBigDecimal(row[5]),
                parseGeometry(row[6])
        );
    }

    private JsonNode parseGeometry(Object geometry) {
        try {
            return objectMapper.readTree(geometry.toString());
        } catch (Exception ex) {
            throw new IllegalStateException("Impossible de lire la géométrie GeoJSON", ex);
        }
    }

    private Map<String, Object> emptyFeatureCollection(boolean truncated) {
        return Map.of(
                "type", "FeatureCollection",
                "features", List.of(),
                "truncated", truncated
        );
    }

    private Integer toInteger(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        return Integer.parseInt(value.toString());
    }

    private BigDecimal toBigDecimal(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal bigDecimal) {
            return bigDecimal;
        }
        return new BigDecimal(value.toString());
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

    private double computeSimplifyTolerance(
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
