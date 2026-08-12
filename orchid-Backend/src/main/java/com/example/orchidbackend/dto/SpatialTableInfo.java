package com.example.orchidbackend.dto;

public record SpatialTableInfo(
        String schema,
        String tableName,
        String geometryColumn,
        int srid,
        String geometryType
) {
    public String qualifiedTable() {
        return schema + "." + tableName;
    }

    public String displayName() {
        return "public".equals(schema) ? tableName : schema + "." + tableName;
    }
}
