package com.example.orchidbackend.model;

import jakarta.persistence.*;
import lombok.*;
import org.locationtech.jts.geom.Geometry;

import java.math.BigDecimal;

@Entity
@Table(name = "parcelles")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Parcelle {

    @Id
    private Integer id;

    @Column(name = "num_titre", length = 50)
    private String numTitre;

    @Column(length = 20)
    private String titref;

    @Column(name = "statut_foncier", length = 20)
    private String statutFoncier;

    @Column(name = "surface_calc", precision = 12, scale = 2)
    private BigDecimal surfaceCalc;

    @Column(name = "surface_adoptee", precision = 12, scale = 2)
    private BigDecimal surfaceAdoptee;

    @Column(name = "code_zone", length = 10)
    private String codeZone;

    @Column(columnDefinition = "geometry(Geometry,26191)")
    private Geometry geom;
}
