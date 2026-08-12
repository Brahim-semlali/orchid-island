package com.example.orchidbackend.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class ZoneSummaryDto {
    private Integer id;
    private String codeZone;
    private String secteur;
    private String layerType;
    private BigDecimal shapeLeng;
    private BigDecimal shapeArea;
}
