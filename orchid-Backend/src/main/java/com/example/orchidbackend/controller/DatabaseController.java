package com.example.orchidbackend.controller;

import com.example.orchidbackend.dto.DatabaseConnectionRequest;
import com.example.orchidbackend.dto.DatabaseConnectionResponse;
import com.example.orchidbackend.service.DynamicDatabaseService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/database")
@RequiredArgsConstructor
@CrossOrigin(origins = {"http://localhost:3000", "http://localhost:3001"})
public class DatabaseController {

    private final DynamicDatabaseService dynamicDatabaseService;

    @PostMapping("/connect")
    public DatabaseConnectionResponse connect(@RequestBody DatabaseConnectionRequest request) {
        return dynamicDatabaseService.connect(request);
    }

    @GetMapping("/{sessionId}/tables")
    public List<String> listTables(@PathVariable String sessionId) {
        return dynamicDatabaseService.listTables(sessionId);
    }

    @GetMapping("/{sessionId}/geojson")
    public Map<String, Object> getGeoJson(
            @PathVariable String sessionId,
            @RequestParam(required = false) List<String> tables,
            @RequestParam(required = false) Double minLon,
            @RequestParam(required = false) Double minLat,
            @RequestParam(required = false) Double maxLon,
            @RequestParam(required = false) Double maxLat,
            @RequestParam(required = false) Integer zoom
    ) {
        return dynamicDatabaseService.getGeoJson(
                sessionId, tables, minLon, minLat, maxLon, maxLat, zoom
        );
    }

    @DeleteMapping("/{sessionId}")
    public Map<String, String> disconnect(@PathVariable String sessionId) {
        dynamicDatabaseService.disconnect(sessionId);
        return Map.of("message", "Déconnecté");
    }
}
