package com.example.orchidbackend.controller;

import com.example.orchidbackend.service.GisPreviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/gis")
@RequiredArgsConstructor
@CrossOrigin(origins = {"http://localhost:3000", "http://localhost:3001"})
public class GisController {

    private final GisPreviewService gisPreviewService;

    /**
     * Preview one or more GIS files.
     * When dealing with MapInfo TAB, the client should send all companion files
     * (.TAB, .DAT, .MAP, .ID) together — they will be placed in the same temp
     * directory so ogr2ogr can read them.
     */
    @PostMapping("/preview")
    public Map<String, Object> preview(
            @RequestParam("file") List<MultipartFile> files) throws IOException {
        return gisPreviewService.previewFiles(files);
    }
}
