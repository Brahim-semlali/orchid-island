package com.example.orchidbackend.dto;

public record DatabaseConnectionRequest(
        String host,
        Integer port,
        String database,
        String username,
        String password
) {
    public String resolvedHost() {
        if (host == null || host.isBlank()) {
            return "db";
        }
        String h = host.trim();
        if ("localhost".equalsIgnoreCase(h) || "127.0.0.1".equalsIgnoreCase(h)) {
            return "db";
        }
        return h;
    }

    public int resolvedPort() {
        return port != null && port > 0 ? port : 5432;
    }

    public String resolvedUsername() {
        return username != null && !username.isBlank() ? username.trim() : "postgres";
    }

    public String resolvedDatabase() {
        return database != null && !database.isBlank() ? database.trim() : "gateone_immo_db";
    }

    public String resolvedPassword() {
        if (password != null && !password.isBlank()) {
            return password;
        }
        String envPass = System.getenv("SPRING_DATASOURCE_PASSWORD");
        if (envPass != null && !envPass.isBlank()) {
            return envPass;
        }
        return "1234";
    }

    public String jdbcUrl() {
        return "jdbc:postgresql://%s:%d/%s".formatted(
                resolvedHost(),
                resolvedPort(),
                resolvedDatabase()
        );
    }
}
