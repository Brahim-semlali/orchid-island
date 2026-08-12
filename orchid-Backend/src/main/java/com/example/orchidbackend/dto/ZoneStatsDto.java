package com.example.orchidbackend.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class ZoneStatsDto {
    private long total;
    private long cadastral;
    private long titres;
    private long totalInDatabase;
}
