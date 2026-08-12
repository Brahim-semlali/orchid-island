package com.example.orchidbackend.model;

import jakarta.persistence.*;
import lombok.*;
import org.locationtech.jts.geom.Polygon;

import java.math.BigDecimal;

@Entity
@Table(name = "zones_cf")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ZoneCf {

    @Id
    private Integer id;

    @Column(name = "code_zone", length = 50)
    private String codeZone;

    @Column(length = 30)
    private String secteur;

    @Column(name = "layer_type", length = 20)
    private String layerType;

    @Column(name = "shape_leng", precision = 14, scale = 3)
    private BigDecimal shapeLeng;

    @Column(name = "shape_area", precision = 14, scale = 3)
    private BigDecimal shapeArea;

    @Column(columnDefinition = "geometry(Polygon,26191)")
    private Polygon geom;
}
