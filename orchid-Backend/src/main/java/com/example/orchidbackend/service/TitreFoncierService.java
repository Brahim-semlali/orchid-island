package com.example.orchidbackend.service;

import com.example.orchidbackend.dto.TitreFoncierDto;
import com.example.orchidbackend.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@Transactional(readOnly = true)
public class TitreFoncierService {

    @PersistenceContext
    private EntityManager entityManager;

    public TitreFoncierDto findByZoneId(Integer zoneId) {
        if (!tableExists("titres_import")) {
            throw new ResourceNotFoundException("Titre foncier introuvable pour la zone: " + zoneId);
        }

        try {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager.createNativeQuery("""
                    SELECT t.mappe,
                           t.titref,
                           t.consistance,
                           t.nature,
                           t.type,
                           t.surf_calc,
                           t.surf_adop
                    FROM zones_cf z
                    JOIN titres_import t ON t.mappe = z.code_zone
                    WHERE z.id = :zoneId
                    LIMIT 1
                    """)
                    .setParameter("zoneId", zoneId)
                    .getResultList();

            if (rows.isEmpty()) {
                throw new ResourceNotFoundException("Titre foncier introuvable pour la zone: " + zoneId);
            }

            Object[] row = rows.get(0);
            return new TitreFoncierDto(
                    (String) row[0],
                    (String) row[1],
                    (String) row[2],
                    (String) row[3],
                    (String) row[4],
                    toDouble(row[5]),
                    toDouble(row[6])
            );
        } catch (Exception ex) {
            throw new ResourceNotFoundException("Titre foncier introuvable pour la zone: " + zoneId);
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
}
