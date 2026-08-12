package com.example.orchidbackend.dto;

public record TitreDetailDto(
        Long id,
        String mappe,
        String nature,
        Integer num,
        String indice,
        String complement,
        String type,
        Integer nbBornes,
        Double surfCalc,
        Double surfAdop,
        String consistance,
        String titref,
        String graphicDetermination,
        String reperage,
        String nomAffaires,
        String secteur
) {}
