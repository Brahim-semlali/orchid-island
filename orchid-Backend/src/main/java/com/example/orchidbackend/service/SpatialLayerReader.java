package com.example.orchidbackend.service;

import com.example.orchidbackend.dto.SpatialTableInfo;
import com.example.orchidbackend.exception.DatabaseConnectionException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
@Slf4j
public class SpatialLayerReader {

    private static final int DEFAULT_SRID = 26191;
    private static final int GEOJSON_PRECISION = 15;
    private static final int MAX_FEATURES_DEFAULT = 4000;

    private final ObjectMapper objectMapper;

    public List<SpatialTableInfo> listSpatialTables(Connection connection) throws SQLException {
        String sql = """
                SELECT 
                    t.table_schema AS f_table_schema,
                    t.table_name AS f_table_name,
                    COALESCE(
                        gc.f_geometry_column,
                        (
                            SELECT c.column_name 
                            FROM information_schema.columns c 
                            WHERE LOWER(c.table_schema) = LOWER(t.table_schema) 
                              AND LOWER(c.table_name) = LOWER(t.table_name) 
                              AND (
                                  LOWER(c.udt_name) LIKE '%geom%' 
                                  OR LOWER(c.udt_name) LIKE '%geog%' 
                                  OR LOWER(c.data_type) LIKE '%geom%'
                                  OR LOWER(c.data_type) LIKE '%user-defined%'
                                  OR LOWER(c.column_name) IN ('geom', 'geometry', 'the_geom', 'wkb_geometry', 'shape', 'geom_4326', 'geometrie')
                                  OR LOWER(c.column_name) LIKE '%geom%'
                                  OR LOWER(c.column_name) LIKE '%shape%'
                              )
                            ORDER BY 
                                CASE 
                                    WHEN LOWER(c.column_name) IN ('geom', 'geometry', 'the_geom', 'wkb_geometry', 'shape') THEN 1
                                    WHEN LOWER(c.udt_name) LIKE '%geom%' THEN 2
                                    ELSE 3
                                END,
                                c.ordinal_position
                            LIMIT 1
                        )
                    ) AS f_geometry_column,
                    COALESCE(gc.srid, 4326) AS srid,
                    COALESCE(gc.type, 'GEOMETRY') AS type
                FROM information_schema.tables t
                LEFT JOIN public.geometry_columns gc 
                    ON LOWER(gc.f_table_schema) = LOWER(t.table_schema) 
                   AND LOWER(gc.f_table_name) = LOWER(t.table_name)
                WHERE t.table_schema NOT IN ('pg_catalog', 'information_schema', 'pg_toast', 'topology', 'tiger', 'tiger_data', 'us_gaz')
                  AND t.table_type = 'BASE TABLE'
                  AND t.table_name NOT IN (
                      'spatial_ref_sys', 'layer', 'topology', 'geometry_columns', 
                      'geography_columns', 'raster_columns', 'raster_overviews', 
                      'flyway_schema_history', 'databasechangelog', 'databasechangeloglock'
                  )
                ORDER BY t.table_schema, t.table_name
                """;

        List<SpatialTableInfo> tables = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                tables.add(new SpatialTableInfo(
                        resultSet.getString(1),
                        resultSet.getString(2),
                        resultSet.getString(3),
                        resultSet.getInt(4),
                        resultSet.getString(5)
                ));
            }
        }
        return tables;
    }

    public Map<String, Object> fetchGeoJson(
            Connection connection,
            List<String> requestedTables,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat,
            Integer zoom
    ) throws SQLException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "FeatureCollection");

        List<JsonNode> features = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> loadedLayers = new LinkedHashSet<>();

        if (requestedTables == null || requestedTables.isEmpty()) {
            payload.put("features", features);
            payload.put("truncated", false);
            payload.put("warnings", warnings);
            payload.put("layers", loadedLayers);
            return payload;
        }

        List<SpatialTableInfo> catalog = listSpatialTables(connection);
        Map<String, SpatialTableInfo> byName = new LinkedHashMap<>();
        for (SpatialTableInfo info : catalog) {
            byName.put(info.tableName().toLowerCase(Locale.ROOT), info);
            byName.put(info.displayName().toLowerCase(Locale.ROOT), info);
        }

        boolean useBbox = minLon != null && minLat != null && maxLon != null && maxLat != null;
        int maxFeatures = resolveFeatureLimit(zoom);
        double simplifyTolerance = resolveSimplifyTolerance(zoom);

        for (String requested : requestedTables) {
            if (requested == null || requested.isBlank()) {
                continue;
            }

            SpatialTableInfo tableInfo = resolveTable(byName, requested.trim());
            if (tableInfo == null) {
                String reqName = requested.trim();
                String schema = "public";
                String tbl = reqName;
                int dot = reqName.indexOf('.');
                if (dot > 0) {
                    schema = reqName.substring(0, dot);
                    tbl = reqName.substring(dot + 1);
                }
                tableInfo = new SpatialTableInfo(schema, tbl, null, 4326, "GEOMETRY");
            }

            try {
                int before = features.size();
                readTableFeatures(
                        connection,
                        tableInfo,
                        features,
                        useBbox,
                        minLon,
                        minLat,
                        maxLon,
                        maxLat,
                        maxFeatures,
                        simplifyTolerance
                );

                // Fallback: if 0 features loaded with bbox filter, retry without bbox filter
                if (features.size() == before && useBbox) {
                    readTableFeatures(
                            connection,
                            tableInfo,
                            features,
                            false,
                            minLon,
                            minLat,
                            maxLon,
                            maxLat,
                            maxFeatures,
                            simplifyTolerance
                    );
                }

                if (features.size() > before) {
                    loadedLayers.add(tableInfo.displayName());
                }
            } catch (Exception ex) {
                log.warn("Erreur lecture table {}: {}", tableInfo.displayName(), ex.getMessage());
                warnings.add(tableInfo.displayName() + ": " + ex.getMessage());
            }
        }

        payload.put("features", features);
        payload.put("truncated", features.size() >= maxFeatures);
        payload.put("warnings", warnings);
        payload.put("layers", loadedLayers);
        return payload;
    }

    private SpatialTableInfo resolveTable(Map<String, SpatialTableInfo> byName, String requested) {
        SpatialTableInfo info = byName.get(requested.toLowerCase(Locale.ROOT));
        if (info != null) {
            return info;
        }

        int dot = requested.indexOf('.');
        if (dot > 0) {
            return byName.get(requested.toLowerCase(Locale.ROOT));
        }

        return null;
    }

    private String findActualGeometryColumn(Connection connection, String schema, String tableName) throws SQLException {
        // 1. Check geometry_columns catalog first
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT f_geometry_column FROM public.geometry_columns WHERE LOWER(f_table_schema) = LOWER(?) AND LOWER(f_table_name) = LOWER(?)"
        )) {
            stmt.setString(1, schema);
            stmt.setString(2, tableName);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next() && rs.getString(1) != null) {
                    return rs.getString(1);
                }
            }
        } catch (Exception ignored) {}

        // 2. Check pg_attribute & pg_type for spatial column
        String pgSql = """
                SELECT a.attname
                FROM pg_attribute a
                JOIN pg_class c ON a.attrelid = c.oid
                JOIN pg_namespace n ON c.relnamespace = n.oid
                JOIN pg_type t ON a.atttypid = t.oid
                WHERE LOWER(n.nspname) = LOWER(?)
                  AND LOWER(c.relname) = LOWER(?)
                  AND a.attnum > 0
                  AND NOT a.attisdropped
                  AND (
                      LOWER(t.typname) IN ('geometry', 'geography', 'st_geometry')
                      OR LOWER(a.attname) IN ('geom', 'geometry', 'the_geom', 'wkb_geometry', 'shape', 'geom_4326', 'geometrie', 'spatial')
                      OR LOWER(a.attname) LIKE '%geom%'
                      OR LOWER(a.attname) LIKE '%shape%'
                  )
                ORDER BY 
                    CASE 
                        WHEN LOWER(t.typname) IN ('geometry', 'geography', 'st_geometry') THEN 1
                        WHEN LOWER(a.attname) IN ('geom', 'geometry', 'the_geom', 'wkb_geometry', 'shape') THEN 2
                        ELSE 3
                    END,
                    a.attnum
                LIMIT 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(pgSql)) {
            stmt.setString(1, schema);
            stmt.setString(2, tableName);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString(1);
                }
            }
        } catch (Exception ignored) {}

        // 3. Fallback: Check information_schema.columns case-insensitively for spatial columns
        String infoSql = """
                SELECT column_name 
                FROM information_schema.columns 
                WHERE LOWER(table_schema) = LOWER(?) AND LOWER(table_name) = LOWER(?)
                  AND (
                      LOWER(udt_name) IN ('geometry', 'geography', 'st_geometry')
                      OR LOWER(udt_name) LIKE '%geom%'
                      OR LOWER(data_type) LIKE '%geom%'
                      OR LOWER(column_name) IN ('geom', 'geometry', 'the_geom', 'wkb_geometry', 'shape', 'geom_4326', 'geometrie', 'spatial')
                      OR LOWER(column_name) LIKE '%geom%'
                      OR LOWER(column_name) LIKE '%shape%'
                  )
                ORDER BY 
                    CASE 
                        WHEN LOWER(column_name) IN ('geom', 'geometry', 'the_geom', 'wkb_geometry', 'shape') THEN 1
                        WHEN LOWER(udt_name) IN ('geometry', 'geography') THEN 2
                        ELSE 3
                    END,
                    ordinal_position
                LIMIT 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(infoSql)) {
            stmt.setString(1, schema);
            stmt.setString(2, tableName);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString(1);
                }
            }
        } catch (Exception ignored) {}

        return null;
    }

    private void readTableFeatures(
            Connection connection,
            SpatialTableInfo table,
            List<JsonNode> features,
            boolean useBbox,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat,
            int maxFeatures,
            double simplifyTolerance
    ) throws SQLException {
        String schema = sanitizeIdentifier(table.schema());
        String tableName = sanitizeIdentifier(table.tableName());

        String actualGeomCol = findActualGeometryColumn(connection, schema, tableName);
        if (actualGeomCol == null && table.geometryColumn() != null && !table.geometryColumn().isBlank()) {
            actualGeomCol = table.geometryColumn();
        }
        if (actualGeomCol == null) {
            log.warn("Table {}.{} ignorée: aucune colonne géométrique reconnue dans PostGIS", schema, tableName);
            return;
        }
        String geomCol = sanitizeIdentifier(actualGeomCol);
        int sourceSrid = table.srid() > 0 ? table.srid() : DEFAULT_SRID;

        String wgs84Geom = """
                CASE
                    WHEN ST_XMax(ST_Envelope(t.%1$s::geometry)) <= 180 AND ST_XMin(ST_Envelope(t.%1$s::geometry)) >= -180 
                        THEN ST_SetSRID(ST_Force2D(t.%1$s::geometry), 4326)
                    WHEN ST_SRID(t.%1$s::geometry) > 0 AND ST_SRID(t.%1$s::geometry) != 4326
                        THEN ST_Transform(ST_Force2D(t.%1$s::geometry), 4326)
                    WHEN ST_XMax(ST_Envelope(t.%1$s::geometry)) > 1000 
                        THEN ST_Transform(ST_SetSRID(ST_Force2D(t.%1$s::geometry), 26191), 4326)
                    ELSE ST_SetSRID(ST_Force2D(t.%1$s::geometry), 4326)
                END
                """.formatted(geomCol, sourceSrid);

        String outputGeom = simplifyTolerance > 0
                ? "ST_SimplifyPreserveTopology(" + wgs84Geom + ", " + simplifyTolerance + ")"
                : wgs84Geom;

        String bboxFilter = "";
        if (useBbox) {
            bboxFilter = """
                    AND ST_Intersects(
                        %s,
                        ST_MakeEnvelope(?, ?, ?, ?, 4326)
                    )
                    """.formatted(wgs84Geom);
        }

        String sql = """
                SELECT jsonb_build_object(
                    'type', 'Feature',
                    'properties', jsonb_strip_nulls(
                        to_jsonb(src) - '%1$s' - 'geojson_geom'
                    ) || jsonb_build_object('_layer', '%2$s'),
                    'geometry', src.geojson_geom
                )::text
                FROM (
                    SELECT
                        t.*,
                        ST_AsGeoJSON(%3$s, %4$d)::jsonb AS geojson_geom
                    FROM %5$s.%6$s t
                    WHERE t.%1$s IS NOT NULL
                      AND NOT ST_IsEmpty(t.%1$s)
                      %7$s
                    LIMIT %8$d
                ) src
                """.formatted(
                geomCol,
                table.displayName(),
                outputGeom,
                GEOJSON_PRECISION,
                schema,
                tableName,
                bboxFilter,
                maxFeatures
        );

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            if (useBbox) {
                statement.setDouble(1, minLon);
                statement.setDouble(2, minLat);
                statement.setDouble(3, maxLon);
                statement.setDouble(4, maxLat);
            }

            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    String json = resultSet.getString(1);
                    if (json == null || json.isBlank()) {
                        continue;
                    }
                    try {
                        JsonNode node = objectMapper.readTree(json);
                        if (node.has("geometry") && !node.get("geometry").isNull()) {
                            features.add(node);
                        }
                    } catch (Exception ignored) {
                        // skip malformed feature
                    }
                }
            }
        } catch (SQLException ex) {
            log.warn("Tentative de lecture secours direct ST_AsGeoJSON pour {}.{}: {}", schema, tableName, ex.getMessage());
            readDirectFallback(connection, schema, tableName, geomCol, table.displayName(), features, maxFeatures);
        }
    }

    private void readDirectFallback(
            Connection connection,
            String schema,
            String tableName,
            String geomCol,
            String layerName,
            List<JsonNode> features,
            int maxFeatures
    ) {
        String sql = """
                SELECT jsonb_build_object(
                    'type', 'Feature',
                    'properties', jsonb_strip_nulls(
                        to_jsonb(src) - '%1$s' - 'geojson_geom'
                    ) || jsonb_build_object('_layer', '%2$s'),
                    'geometry', src.geojson_geom
                )::text
                FROM (
                    SELECT
                        t.*,
                        ST_AsGeoJSON(
                            CASE 
                                WHEN ST_XMax(ST_Envelope(t.%1$s::geometry)) <= 180 AND ST_XMin(ST_Envelope(t.%1$s::geometry)) >= -180 
                                    THEN ST_SetSRID(ST_Force2D(t.%1$s::geometry), 4326)
                                ELSE ST_Transform(ST_SetSRID(ST_Force2D(t.%1$s::geometry), 26191), 4326)
                            END, 
                            %3$d
                        )::jsonb AS geojson_geom
                    FROM %4$s.%5$s t
                    WHERE t.%1$s IS NOT NULL
                    LIMIT %6$d
                ) src
                """.formatted(
                geomCol,
                layerName,
                GEOJSON_PRECISION,
                schema,
                tableName,
                maxFeatures
        );

        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                String json = rs.getString(1);
                if (json != null && !json.isBlank()) {
                    try {
                        JsonNode node = objectMapper.readTree(json);
                        if (node.has("geometry") && !node.get("geometry").isNull()) {
                            features.add(node);
                        }
                    } catch (Exception ignored) {}
                }
            }
        } catch (Exception ex) {
            log.error("Échec du secours direct pour {}.{}: {}", schema, tableName, ex.getMessage());
        }
    }

    private int resolveFeatureLimit(Integer zoom) {
        if (zoom == null) {
            return MAX_FEATURES_DEFAULT;
        }
        if (zoom >= 15) {
            return 8000;
        }
        if (zoom >= 12) {
            return 5000;
        }
        return 2500;
    }

    private double resolveSimplifyTolerance(Integer zoom) {
        if (zoom == null) {
            return 0.00005;
        }
        if (zoom >= 16) {
            return 0;
        }
        if (zoom >= 14) {
            return 0.000005;
        }
        if (zoom >= 12) {
            return 0.00002;
        }
        if (zoom >= 10) {
            return 0.00008;
        }
        return 0.0003;
    }

    private String sanitizeIdentifier(String value) {
        if (value == null || !value.matches("^[a-zA-Z_][a-zA-Z0-9_]*$")) {
            throw new DatabaseConnectionException("Identifiant SQL invalide: " + value);
        }
        return value;
    }
}
