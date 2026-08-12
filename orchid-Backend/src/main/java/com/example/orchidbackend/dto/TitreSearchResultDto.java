package com.example.orchidbackend.dto;

public record TitreSearchResultDto(
        Long id,
        String mappe,
        String titref,
        String nature,
        Integer num,
        String indice,
        String secteur,
        Double minLon,
        Double minLat,
        Double maxLon,
        Double maxLat
) {}
