package com.example.orchidbackend.controller;

import com.example.orchidbackend.dto.ZoneDetailDto;
import com.example.orchidbackend.dto.ZoneStatsDto;
import com.example.orchidbackend.dto.ZoneSummaryDto;
import com.example.orchidbackend.service.ZoneService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/zones")
@RequiredArgsConstructor
@CrossOrigin(origins = {"http://localhost:3000", "http://localhost:3001"})
public class ZoneController {

    private final ZoneService zoneService;

    @GetMapping
    public List<ZoneSummaryDto> getZones(
            @RequestParam(required = false) List<String> secteur,
            @RequestParam(required = false) String q
    ) {
        return zoneService.findAll(secteur, q);
    }

    @GetMapping("/geojson")
    public Map<String, Object> getZonesGeoJson(
            @RequestParam(required = false) List<String> secteur,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String layerType,
            @RequestParam(required = false) Double minLon,
            @RequestParam(required = false) Double minLat,
            @RequestParam(required = false) Double maxLon,
            @RequestParam(required = false) Double maxLat,
            @RequestParam(required = false) Integer zoom
    ) {
        return zoneService.findGeoJson(secteur, q, layerType, minLon, minLat, maxLon, maxLat, zoom);
    }

    @GetMapping("/stats")
    public ZoneStatsDto getStats(
            @RequestParam(required = false) List<String> secteur,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String layerType,
            @RequestParam(required = false) Double minLon,
            @RequestParam(required = false) Double minLat,
            @RequestParam(required = false) Double maxLon,
            @RequestParam(required = false) Double maxLat
    ) {
        return zoneService.getStats(secteur, q, layerType, minLon, minLat, maxLon, maxLat);
    }

    @GetMapping("/secteurs")
    public List<String> getSecteurs() {
        return zoneService.findSecteurs();
    }

    @GetMapping("/{id}")
    public ZoneDetailDto getZoneById(@PathVariable Integer id) {
        return zoneService.findById(id);
    }
}
