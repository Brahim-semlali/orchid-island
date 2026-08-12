package com.example.orchidbackend.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PostgisLayerService {

    private final SpatialLayerReader spatialLayerReader;

    @PersistenceContext
    private EntityManager entityManager;

    @SuppressWarnings("unchecked")
    public List<String> listTables() {
        try {
            return entityManager.createNativeQuery("""
                    SELECT CASE
                        WHEN t.table_schema = 'public' THEN t.table_name
                        ELSE t.table_schema || '.' || t.table_name
                    END
                    FROM information_schema.tables t
                    WHERE t.table_schema NOT IN ('pg_catalog', 'information_schema', 'pg_toast', 'topology')
                      AND t.table_type = 'BASE TABLE'
                      AND t.table_name NOT IN (
                          'spatial_ref_sys', 'layer', 'topology', 'geometry_columns', 
                          'geography_columns', 'raster_columns', 'raster_overviews', 
                          'flyway_schema_history', 'databasechangelog', 'databasechangeloglock'
                      )
                    ORDER BY 1
                    """).getResultList();
        } catch (Exception ex) {
            return List.of();
        }
    }

    public Map<String, Object> getGeoJson(
            List<String> tables,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat,
            Integer zoom
    ) {
        Session session = entityManager.unwrap(Session.class);
        return session.doReturningWork(connection -> spatialLayerReader.fetchGeoJson(
                connection,
                tables,
                minLon,
                minLat,
                maxLon,
                maxLat,
                zoom
        ));
    }
}
