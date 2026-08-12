package com.example.orchidbackend.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class TitreStatsDto {
    private long total;
    private long visible;
    private boolean truncated;
}
