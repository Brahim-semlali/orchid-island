package com.example.orchidbackend.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ZoneDetailDto {
    private Integer id;
    private String codeZone;
    private String secteur;
    private String layerType;
    private BigDecimal shapeLeng;
    private BigDecimal shapeArea;
    private JsonNode geometryGeoJson;
}
