package com.example.orchidbackend.controller;

import com.example.orchidbackend.service.PostgisLayerService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/postgis")
@RequiredArgsConstructor
@CrossOrigin(origins = {"http://localhost:3000", "http://localhost:3001"})
public class PostgisController {

    private final PostgisLayerService postgisLayerService;

    @GetMapping("/tables")
    public List<String> listTables() {
        return postgisLayerService.listTables();
    }

    @GetMapping("/geojson")
    public Map<String, Object> getGeoJson(
            @RequestParam(required = false) List<String> tables,
            @RequestParam(required = false) Double minLon,
            @RequestParam(required = false) Double minLat,
            @RequestParam(required = false) Double maxLon,
            @RequestParam(required = false) Double maxLat,
            @RequestParam(required = false) Integer zoom
    ) {
        return postgisLayerService.getGeoJson(tables, minLon, minLat, maxLon, maxLat, zoom);
    }
}
