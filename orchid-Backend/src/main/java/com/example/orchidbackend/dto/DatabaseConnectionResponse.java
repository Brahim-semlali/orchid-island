package com.example.orchidbackend.dto;

import java.util.List;

public record DatabaseConnectionResponse(
        String sessionId,
        String host,
        String database,
        boolean postgis,
        int tableCount,
        List<String> tables
) {
}
