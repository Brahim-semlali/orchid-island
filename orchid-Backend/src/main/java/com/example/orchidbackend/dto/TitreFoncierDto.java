package com.example.orchidbackend.dto;

public record TitreFoncierDto(
        String mappe,
        String titref,
        String consistance,
        String nature,
        String type,
        Double surfCalc,
        Double surfAdop
) {}
