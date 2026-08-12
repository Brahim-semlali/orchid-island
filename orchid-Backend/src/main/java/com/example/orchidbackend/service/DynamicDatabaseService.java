package com.example.orchidbackend.service;

import com.example.orchidbackend.dto.DatabaseConnectionRequest;
import com.example.orchidbackend.dto.DatabaseConnectionResponse;
import com.example.orchidbackend.dto.SpatialTableInfo;
import com.example.orchidbackend.exception.DatabaseConnectionException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class DynamicDatabaseService {

    private static final Duration SESSION_TTL = Duration.ofHours(2);

    private final SpatialLayerReader spatialLayerReader;
    private final Map<String, SessionEntry> sessions = new ConcurrentHashMap<>();

    public DatabaseConnectionResponse connect(DatabaseConnectionRequest request) {
        validateRequest(request);

        try (Connection connection = openConnection(request)) {
            List<SpatialTableInfo> tables = spatialLayerReader.listSpatialTables(connection);
            boolean postgis = hasPostgis(connection);

            String sessionId = UUID.randomUUID().toString();
            sessions.put(sessionId, new SessionEntry(request, Instant.now()));

            List<String> tableNames = tables.stream()
                    .map(SpatialTableInfo::displayName)
                    .toList();

            return new DatabaseConnectionResponse(
                    sessionId,
                    request.host().trim(),
                    request.database().trim(),
                    postgis,
                    tableNames.size(),
                    tableNames
            );
        } catch (SQLException ex) {
            throw new DatabaseConnectionException("Connexion échouée: " + ex.getMessage(), ex);
        }
    }

    public List<String> listTables(String sessionId) {
        DatabaseConnectionRequest request = resolveSession(sessionId);
        try (Connection connection = openConnection(request)) {
            return spatialLayerReader.listSpatialTables(connection).stream()
                    .map(SpatialTableInfo::displayName)
                    .toList();
        } catch (SQLException ex) {
            throw new DatabaseConnectionException("Impossible de lister les tables: " + ex.getMessage(), ex);
        }
    }

    public Map<String, Object> getGeoJson(
            String sessionId,
            List<String> tables,
            Double minLon,
            Double minLat,
            Double maxLon,
            Double maxLat,
            Integer zoom
    ) {
        DatabaseConnectionRequest request = resolveSession(sessionId);

        try (Connection connection = openConnection(request)) {
            return spatialLayerReader.fetchGeoJson(
                    connection,
                    tables,
                    minLon,
                    minLat,
                    maxLon,
                    maxLat,
                    zoom
            );
        } catch (SQLException ex) {
            throw new DatabaseConnectionException("Impossible de lire les géométries: " + ex.getMessage(), ex);
        }
    }

    public void disconnect(String sessionId) {
        sessions.remove(sessionId);
    }

    private DatabaseConnectionRequest resolveSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new DatabaseConnectionException("Session invalide");
        }

        SessionEntry entry = sessions.get(sessionId);
        if (entry == null) {
            throw new DatabaseConnectionException("Session expirée ou introuvable — reconnectez-vous");
        }

        if (Duration.between(entry.createdAt(), Instant.now()).compareTo(SESSION_TTL) > 0) {
            sessions.remove(sessionId);
            throw new DatabaseConnectionException("Session expirée — reconnectez-vous");
        }

        return entry.request();
    }

    private void validateRequest(DatabaseConnectionRequest request) {
        if (request == null) {
            throw new DatabaseConnectionException("Paramètres de connexion manquants");
        }
        if (request.host() == null || request.host().isBlank()) {
            throw new DatabaseConnectionException("Hôte requis");
        }
        if (request.database() == null || request.database().isBlank()) {
            throw new DatabaseConnectionException("Nom de base de données requis");
        }
    }

    private Connection openConnection(DatabaseConnectionRequest request) throws SQLException {
        try {
            return DriverManager.getConnection(
                    request.jdbcUrl(),
                    request.resolvedUsername(),
                    request.resolvedPassword()
            );
        } catch (SQLException ex) {
            throw new DatabaseConnectionException(
                    "Connexion échouée à " + request.host() + "/" + request.database() + ": " + ex.getMessage(),
                    ex
            );
        }
    }

    private boolean hasPostgis(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT EXISTS(SELECT 1 FROM pg_extension WHERE extname = 'postgis')")) {
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() && resultSet.getBoolean(1);
            }
        }
    }

    private record SessionEntry(DatabaseConnectionRequest request, Instant createdAt) {
    }
}
