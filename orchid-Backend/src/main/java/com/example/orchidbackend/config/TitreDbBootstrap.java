package com.example.orchidbackend.config;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

@Component
@Slf4j
public class TitreDbBootstrap {

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @EventListener(ApplicationReadyEvent.class)
    public void ensureSpatialIndexes() {
        createIndexSafely("idx_titres_import_geom", "titres_import", "geom");
        createIndexSafely("idx_ressort_gueliz_geom", "ressort_c_f_gueliz_import", "geom");
        createIndexSafely("idx_ressort_menara_geom", "ressort_c_f_menara_import", "geom");
        createIndexSafely("idx_ressort_syba_geom", "ressort_c_f_syba_import", "geom");
    }

    private void createIndexSafely(String name, String table, String column) {
        TransactionStatus status = transactionManager.getTransaction(new DefaultTransactionDefinition());
        try {
            Number count = (Number) entityManager.createNativeQuery(
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_name = :tableName"
            ).setParameter("tableName", table).getSingleResult();

            if (count != null && count.longValue() > 0) {
                entityManager.createNativeQuery(
                        "CREATE INDEX IF NOT EXISTS " + name + " ON " + table + " USING GIST (" + column + ")"
                ).executeUpdate();
                transactionManager.commit(status);
                log.info("Index {} prêt sur la table {}", name, table);
            } else {
                transactionManager.rollback(status);
                log.info("Table {} non trouvée, saut de la création de l'index {}", table, name);
            }
        } catch (Exception ex) {
            if (!status.isCompleted()) {
                transactionManager.rollback(status);
            }
            log.warn("Impossible de créer l'index {} sur {}: {}", name, table, ex.getMessage());
        }
    }
}
