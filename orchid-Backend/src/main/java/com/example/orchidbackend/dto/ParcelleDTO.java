package com.example.orchidbackend.dto;

import java.math.BigDecimal;

public record ParcelleDTO(
        Long id,
        String numTitre,
        String titref,
        String statutFoncier,
        BigDecimal surfaceCalc,
        BigDecimal surfaceAdoptee
) {}