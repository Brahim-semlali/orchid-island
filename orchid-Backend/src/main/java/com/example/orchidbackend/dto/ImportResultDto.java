package com.example.orchidbackend.dto;

public record ImportResultDto(
        long imported,
        long total,
        String message,
        String format
) {}
