package com.example.orchidbackend.controller;

import com.example.orchidbackend.dto.ImportResultDto;
import com.example.orchidbackend.dto.TitreDetailDto;
import com.example.orchidbackend.dto.TitreSearchResultDto;
import com.example.orchidbackend.dto.TitreStatsDto;
import com.example.orchidbackend.service.TitreImportService;
import com.example.orchidbackend.service.TitreUploadService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/titres")
@RequiredArgsConstructor
@CrossOrigin(origins = {"http://localhost:3000", "http://localhost:3001"})
public class TitreController {

    private final TitreImportService titreImportService;
    private final TitreUploadService titreUploadService;

    @GetMapping("/geojson")
    public Map<String, Object> getGeoJson(
            @RequestParam(required = false) List<String> secteur,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Double minLon,
            @RequestParam(required = false) Double minLat,
            @RequestParam(required = false) Double maxLon,
            @RequestParam(required = false) Double maxLat,
            @RequestParam(required = false) Integer zoom
    ) {
        return titreImportService.findGeoJson(secteur, q, minLon, minLat, maxLon, maxLat, zoom);
    }

    @GetMapping("/stats")
    public TitreStatsDto getStats(
            @RequestParam(required = false) List<String> secteur,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Double minLon,
            @RequestParam(required = false) Double minLat,
            @RequestParam(required = false) Double maxLon,
            @RequestParam(required = false) Double maxLat
    ) {
        return titreImportService.getStats(secteur, q, minLon, minLat, maxLon, maxLat);
    }

    @GetMapping("/secteurs")
    public List<String> getSecteurs() {
        return titreImportService.findSecteurs();
    }

    @GetMapping("/search")
    public List<TitreSearchResultDto> searchTitres(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) List<String> secteur,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return titreImportService.searchTitres(q, secteur, limit);
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportResultDto importTitres(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "replace", defaultValue = "true") boolean replace
    ) throws IOException {
        return titreUploadService.importFile(file, replace);
    }

    @GetMapping("/{id}")
    public TitreDetailDto getById(@PathVariable Long id) {
        return titreImportService.findById(id);
    }
}
