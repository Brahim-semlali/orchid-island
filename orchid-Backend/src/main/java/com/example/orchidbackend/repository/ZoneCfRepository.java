package com.example.orchidbackend.repository;

import com.example.orchidbackend.model.ZoneCf;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ZoneCfRepository extends JpaRepository<ZoneCf, Integer> {

    @Query(value = """
            SELECT secteur FROM (
                SELECT 'Gueliz' AS secteur
                UNION ALL SELECT 'Menara'
                UNION ALL SELECT 'Syba'
            ) s
            ORDER BY secteur
            """, nativeQuery = true)
    List<String> findDistinctSecteurs();
}
