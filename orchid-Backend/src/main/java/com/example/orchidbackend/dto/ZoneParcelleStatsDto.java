package com.example.orchidbackend.dto;

import java.math.BigDecimal;

public record ZoneParcelleStatsDto(
        long nombreParcelles,
        BigDecimal surfaceTotaleParcelles
) {}
