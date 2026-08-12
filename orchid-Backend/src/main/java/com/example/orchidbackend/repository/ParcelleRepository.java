package com.example.orchidbackend.repository;

import com.example.orchidbackend.model.Parcelle;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ParcelleRepository extends JpaRepository<Parcelle, Integer> {

    List<Parcelle> findByCodeZone(String codeZone);

    Page<Parcelle> findByCodeZone(String codeZone, Pageable pageable);

    @Query("""
            SELECT p FROM Parcelle p
            WHERE p.codeZone = :codeZone
              AND (:q IS NULL OR p.numTitre ILIKE :q OR p.titref ILIKE :q)
            ORDER BY p.numTitre
            """)
    Page<Parcelle> findByCodeZoneAndSearch(
            @Param("codeZone") String codeZone,
            @Param("q") String q,
            Pageable pageable
    );

    @Query("SELECT COUNT(p), COALESCE(SUM(p.surfaceCalc), 0) FROM Parcelle p WHERE p.codeZone = :codeZone")
    Object[] getStatsByCodeZone(@Param("codeZone") String codeZone);
}
