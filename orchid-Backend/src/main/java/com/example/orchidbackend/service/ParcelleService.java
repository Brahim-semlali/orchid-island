package com.example.orchidbackend.service;

import com.example.orchidbackend.dto.ParcelleDTO;
import com.example.orchidbackend.dto.ParcellePageDto;
import com.example.orchidbackend.dto.ZoneParcelleStatsDto;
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
public class ParcelleService {

    @PersistenceContext
    private EntityManager entityManager;

    public ParcellePageDto findPageByZoneId(Integer zoneId, int page, int size, String q) {
        String searchPattern = normalizeSearch(q);
        long total = countByZoneId(zoneId, searchPattern);

        StringBuilder sql = new StringBuilder("""
                SELECT p.id,
                       p.num_titre,
                       p.titref,
                       p.statut_foncier,
                       p.surface_calc,
                       p.surface_adoptee
                FROM parcelles p
                INNER JOIN zones_cf z ON z.id = :zoneId AND ST_Intersects(p.geom, z.geom)
                WHERE 1 = 1
                """);

        Map<String, Object> params = new HashMap<>();
        params.put("zoneId", zoneId);
        appendSearchFilter(sql, params, searchPattern);
        sql.append(" ORDER BY p.num_titre LIMIT :limit OFFSET :offset");
        params.put("limit", size);
        params.put("offset", (long) page * size);

        @SuppressWarnings("unchecked")
        List<Object[]> rows = createQuery(sql.toString(), params).getResultList();

        List<ParcelleDTO> content = rows.stream().map(this::toDto).toList();
        int totalPages = size == 0 ? 0 : (int) Math.ceil((double) total / size);

        return new ParcellePageDto(content, total, totalPages, page, size);
    }

    public ZoneParcelleStatsDto getStatsByZoneId(Integer zoneId) {
        Object[] result = (Object[]) entityManager.createNativeQuery("""
                SELECT COUNT(p.id), COALESCE(SUM(p.surface_calc), 0)
                FROM parcelles p
                INNER JOIN zones_cf z ON z.id = :zoneId AND ST_Intersects(p.geom, z.geom)
                """)
                .setParameter("zoneId", zoneId)
                .getSingleResult();

        return new ZoneParcelleStatsDto(
                ((Number) result[0]).longValue(),
                toBigDecimal(result[1])
        );
    }

    private long countByZoneId(Integer zoneId, String searchPattern) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(p.id)
                FROM parcelles p
                INNER JOIN zones_cf z ON z.id = :zoneId AND ST_Intersects(p.geom, z.geom)
                WHERE 1 = 1
                """);

        Map<String, Object> params = new HashMap<>();
        params.put("zoneId", zoneId);
        appendSearchFilter(sql, params, searchPattern);

        return ((Number) createQuery(sql.toString(), params).getSingleResult()).longValue();
    }

    private void appendSearchFilter(StringBuilder sql, Map<String, Object> params, String searchPattern) {
        if (searchPattern == null) {
            return;
        }
        sql.append(" AND (CAST(p.num_titre AS TEXT) ILIKE :q OR p.titref ILIKE :q)");
        params.put("q", searchPattern);
    }

    private Query createQuery(String sql, Map<String, Object> params) {
        Query query = entityManager.createNativeQuery(sql);
        params.forEach(query::setParameter);
        return query;
    }

    private ParcelleDTO toDto(Object[] row) {
        return new ParcelleDTO(
                ((Number) row[0]).longValue(),
                row[1] != null ? row[1].toString() : null,
                (String) row[2],
                (String) row[3],
                toBigDecimal(row[4]),
                toBigDecimal(row[5])
        );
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

    private String normalizeSearch(String q) {
        if (q == null) {
            return null;
        }
        String trimmed = q.trim();
        return trimmed.isEmpty() ? null : "%" + trimmed + "%";
    }
}
