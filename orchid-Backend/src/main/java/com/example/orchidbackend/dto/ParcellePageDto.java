package com.example.orchidbackend.dto;

import java.util.List;

public record ParcellePageDto(
        List<ParcelleDTO> content,
        long totalElements,
        int totalPages,
        int page,
        int size
) {}
