package com.example.orchidbackend.service;

import com.example.orchidbackend.exception.InvalidImportException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.geotools.data.FileDataStore;
import org.geotools.data.FileDataStoreFinder;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.geotools.geojson.geom.GeometryJSON;
import org.geotools.geometry.jts.JTS;
import org.geotools.referencing.CRS;
import org.locationtech.jts.geom.Geometry;
import org.opengis.feature.simple.SimpleFeature;
import org.opengis.feature.simple.SimpleFeatureType;
import org.opengis.referencing.crs.CoordinateReferenceSystem;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
@RequiredArgsConstructor
@Slf4j
public class GisPreviewService {

    private static final int MAX_FEATURES = 5000;
    private static final CoordinateReferenceSystem WGS84 = org.geotools.referencing.crs.DefaultGeographicCRS.WGS84;
    private static final GeometryJSON GEOMETRY_JSON = new GeometryJSON(8);

    private final ObjectMapper objectMapper;

    /**
     * Preview a list of files uploaded together.
     * All files are written to the SAME temp directory so that ogr2ogr can
     * resolve MapInfo companion files (.DAT, .MAP, .ID) relative to the .TAB.
     */
    public Map<String, Object> previewFiles(List<MultipartFile> files) throws IOException {
        if (files == null || files.isEmpty()) {
            throw new InvalidImportException("Aucun fichier sélectionné");
        }

        Path tempDir = Files.createTempDirectory("orchid-preview-");
        try {
            // Write every uploaded file to the shared temp directory
            for (MultipartFile mf : files) {
                if (mf == null || mf.isEmpty()) continue;
                String name = mf.getOriginalFilename() != null ? mf.getOriginalFilename() : "upload";
                if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    unzip(mf.getInputStream(), tempDir);
                } else {
                    Path target = tempDir.resolve(sanitizeFilename(name));
                    Files.copy(mf.getInputStream(), target);
                }
            }
            return previewFromDirectory(tempDir,
                    files.get(0).getOriginalFilename() != null ? files.get(0).getOriginalFilename() : "upload");
        } finally {
            deleteRecursively(tempDir);
        }
    }

    /** Legacy single-file entry point kept for backward compatibility. */
    public Map<String, Object> previewFile(MultipartFile file) throws IOException {
        return previewFiles(java.util.List.of(file));
    }

    private Map<String, Object> previewFromDirectory(Path directory, String sourceName) throws IOException {
        try (Stream<Path> stream = Files.walk(directory)) {
            List<Path> candidates = stream
                    .filter(Files::isRegularFile)
                    .filter(this::isPreviewable)
                    .sorted(Comparator.comparingInt(this::previewPriority))
                    .toList();

            if (candidates.isEmpty()) {
                throw new InvalidImportException(
                        "Aucun format reconnu. Formats supportés : "
                      + "GeoJSON, Shapefile (.shp), MapInfo (.tab), DXF, KML/KMZ, GeoPackage (.gpkg), GML, GPX, CSV"
                );
            }

            return previewFromPath(candidates.get(0), sourceName);
        }
    }

    private Map<String, Object> previewFromPath(Path path, String sourceName) throws IOException {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);

        if (name.endsWith(".geojson") || name.endsWith(".json")) {
            return previewGeoJson(Files.readString(path), sourceName);
        }

        if (name.endsWith(".shp")) {
            return previewShapefile(path, sourceName);
        }

        // All other vector formats are handled via ogr2ogr
        if (isOgrFormat(name)) {
            return previewViaOgr(path, sourceName);
        }

        throw new InvalidImportException("Format non supporté pour l'aperçu: " + path.getFileName());
    }

    private Map<String, Object> previewGeoJson(String content, String sourceName) throws IOException {
        // Sanitize NaN / Infinity tokens (QGIS/ArcGIS exports)
        String sanitized = content
                .replaceAll(":\\s*NaN\\b", ": null")
                .replaceAll(":\\s*-?Infinity\\b", ": null")
                .replaceAll(",\\s*NaN\\b", ", null")
                .replaceAll(",\\s*-?Infinity\\b", ", null")
                .replaceAll("\\[\\s*NaN\\b", "[null")
                .replaceAll("\\[\\s*-?Infinity\\b", "[null")
                .replaceAll("\\bNaN(?=\\s*[,\\]\\}])", "null")
                .replaceAll("\\b-?Infinity(?=\\s*[,\\]\\}])", "null");

        JsonNode root = objectMapper.readTree(sanitized);
        JsonNode features = root.get("features");

        if (features == null || !features.isArray()) {
            throw new InvalidImportException("GeoJSON invalide: FeatureCollection attendue");
        }

        // ── Detect source CRS from the optional GeoJSON 'crs' member ──────────
        CoordinateReferenceSystem sourceCrs = detectGeoJsonCrs(root);
        boolean needsReprojection = sourceCrs != null && !isWgs84(sourceCrs);

        // ── If no declared CRS, probe first coordinates for out-of-range values ─
        if (sourceCrs == null) {
            double[] sample = sampleFirstCoordinate(features);
            if (sample != null && isOutOfWgs84Range(sample)) {
                // Coordinates look projected (e.g. Lambert Maroc meters).
                // Fall back to ogr2ogr which auto-detects the CRS.
                log.warn("[{}] Coordonnées hors WGS84 ({}, {}): tentative ogr2ogr",
                        sourceName, sample[0], sample[1]);
                return previewGeoJsonViaGeoTools(content, features, sample, sourceName);
            }
        }

        ArrayNode outputFeatures = objectMapper.createArrayNode();
        int count = 0;

        for (JsonNode feature : features) {
            if (count >= MAX_FEATURES) break;

            JsonNode geometry = feature.get("geometry");
            if (geometry == null || geometry.isNull()) continue;

            JsonNode finalGeometry = geometry;
            if (needsReprojection) {
                try {
                    Geometry jtsGeom = GEOMETRY_JSON.read(geometry.toString());
                    Geometry wgs84Geom = JTS.transform(jtsGeom,
                            CRS.findMathTransform(sourceCrs, WGS84, true));
                    finalGeometry = geometryToJson(wgs84Geom);
                } catch (Exception ex) {
                    log.debug("Reprojection ignorée pour une entité: {}", ex.getMessage());
                    continue; // skip unreprojectable feature
                }
            }

            ObjectNode normalized = objectMapper.createObjectNode();
            normalized.put("type", "Feature");
            normalized.set("properties", feature.has("properties") ? feature.get("properties") : objectMapper.createObjectNode());
            normalized.set("geometry", finalGeometry);
            outputFeatures.add(normalized);
            count++;
        }

        return buildCollection(outputFeatures, sourceName, features.size() > MAX_FEATURES);
    }

    /** Read the optional GeoJSON 'crs' member (OGC spec, used by QGIS/ArcGIS exports). */
    private CoordinateReferenceSystem detectGeoJsonCrs(JsonNode root) {
        JsonNode crsNode = root.get("crs");
        if (crsNode == null || crsNode.isNull()) return null;
        try {
            String type = crsNode.path("type").asText("");
            JsonNode props = crsNode.get("properties");
            if (props == null) return null;
            if ("name".equalsIgnoreCase(type)) {
                String name = props.path("name").asText("");
                // Handles URNs like "urn:ogc:def:crs:EPSG::26191" and plain "EPSG:26191"
                String epsg = name.replaceAll(".*EPSG[::](\\d+).*", "EPSG:$1");
                if (epsg.startsWith("EPSG:")) {
                    return CRS.decode(epsg, true);
                }
            }
        } catch (Exception ex) {
            log.debug("CRS GeoJSON non décodé: {}", ex.getMessage());
        }
        return null;
    }

    private boolean isWgs84(CoordinateReferenceSystem crs) {
        try {
            return CRS.equalsIgnoreMetadata(crs, WGS84) ||
                   CRS.lookupEpsgCode(crs, false) != null &&
                   (CRS.lookupEpsgCode(crs, false) == 4326 || CRS.lookupEpsgCode(crs, false) == 4269);
        } catch (Exception e) {
            return false;
        }
    }

    /** Sample the first numeric coordinate pair from the features array. */
    private double[] sampleFirstCoordinate(JsonNode features) {
        for (JsonNode feature : features) {
            JsonNode geom = feature.path("geometry");
            JsonNode coords = geom.path("coordinates");
            if (coords.isMissingNode()) continue;
            double[] pair = findFirstPair(coords);
            if (pair != null) return pair;
        }
        return null;
    }

    private double[] findFirstPair(JsonNode node) {
        if (!node.isArray() || node.size() == 0) return null;
        JsonNode first = node.get(0);
        if (first.isNumber()) {
            // This is a coordinate pair: [x, y]
            if (node.size() >= 2 && node.get(1).isNumber()) {
                return new double[]{ node.get(0).asDouble(), node.get(1).asDouble() };
            }
            return null;
        }
        return findFirstPair(first); // recurse into nested arrays
    }

    private boolean isOutOfWgs84Range(double[] xy) {
        return Math.abs(xy[0]) > 180 || Math.abs(xy[1]) > 90;
    }

    /**
     * Pure-GeoTools reprojection for GeoJSON files whose coordinates are outside WGS84 bounds
     * but have no declared CRS member. Tries a prioritised list of common Moroccan / North-African
     * EPSG codes and picks the first one that produces output within WGS84 geographic bounds.
     * No ogr2ogr, no PROJ database conflict.
     */
    private static final List<String> CANDIDATE_CRS_CODES = List.of(
            "EPSG:26191",  // Lambert Maroc Nord (la plus courante dans les exports QGIS marocains)
            "EPSG:26192",  // Lambert Maroc Sud
            "EPSG:32629",  // UTM zone 29N
            "EPSG:32630",  // UTM zone 30N
            "EPSG:3161",   // RGM04 / UTM zone 29N
            "EPSG:26191",  // Mercator Maroc
            "EPSG:2154",   // Lambert-93 (français)
            "EPSG:3395"    // World Mercator
    );

    private Map<String, Object> previewGeoJsonViaGeoTools(
            String content, JsonNode features, double[] sampleCoord, String sourceName) throws IOException {

        // Find the first CRS that reprojects the sample coordinate into WGS84 bounds
        CoordinateReferenceSystem bestCrs = null;
        for (String code : CANDIDATE_CRS_CODES) {
            try {
                CoordinateReferenceSystem candidate = CRS.decode(code, true);
                Geometry pt = new org.locationtech.jts.geom.GeometryFactory()
                        .createPoint(new org.locationtech.jts.geom.Coordinate(sampleCoord[0], sampleCoord[1]));
                Geometry wgs84Pt = JTS.transform(pt, CRS.findMathTransform(candidate, WGS84, true));
                org.locationtech.jts.geom.Coordinate c = wgs84Pt.getCoordinate();
                if (c.x >= -180 && c.x <= 180 && c.y >= -90 && c.y <= 90) {
                    bestCrs = candidate;
                    log.info("[{}] CRS détecté automatiquement: {}", sourceName, code);
                    break;
                }
            } catch (Exception ignored) {
                // try next
            }
        }

        if (bestCrs == null) {
            throw new InvalidImportException(
                "Impossible de détecter la projection du fichier GeoJSON automatiquement. "
              + "Reprojetez en EPSG:4326 avec QGIS : Exporter → Enregistrer les entités sous → SCR: EPSG:4326."
            );
        }

        // Reproject all features using the detected CRS
        final CoordinateReferenceSystem sourceCrs = bestCrs;
        ArrayNode outputFeatures = objectMapper.createArrayNode();
        int count = 0;
        for (JsonNode feature : features) {
            if (count >= MAX_FEATURES) break;
            JsonNode geometry = feature.get("geometry");
            if (geometry == null || geometry.isNull()) continue;
            try {
                Geometry jtsGeom = GEOMETRY_JSON.read(geometry.toString());
                Geometry wgs84Geom = JTS.transform(jtsGeom,
                        CRS.findMathTransform(sourceCrs, WGS84, true));
                ObjectNode normalized = objectMapper.createObjectNode();
                normalized.put("type", "Feature");
                normalized.set("properties", feature.has("properties") ? feature.get("properties") : objectMapper.createObjectNode());
                normalized.set("geometry", geometryToJson(wgs84Geom));
                outputFeatures.add(normalized);
                count++;
            } catch (Exception ex) {
                log.debug("Feature ignorée lors reprojection: {}", ex.getMessage());
            }
        }

        if (outputFeatures.isEmpty()) {
            throw new InvalidImportException(
                "Aucune entité n'a pu être reprojetée. Vérifiez la projection du fichier."
            );
        }
        return buildCollection(outputFeatures, sourceName, features.size() > MAX_FEATURES);
    }

    private Map<String, Object> previewShapefile(Path shpFile, String sourceName) throws IOException {
        FileDataStore store = FileDataStoreFinder.getDataStore(shpFile.toFile());
        if (store == null) {
            throw new InvalidImportException("Impossible de lire le shapefile");
        }

        CoordinateReferenceSystem sourceCrs = store.getSchema().getCoordinateReferenceSystem();
        ArrayNode outputFeatures = objectMapper.createArrayNode();
        int count = 0;
        boolean truncated = false;

        try (SimpleFeatureIterator iterator = store.getFeatureSource().getFeatures().features()) {
            while (iterator.hasNext()) {
                if (count >= MAX_FEATURES) {
                    truncated = true;
                    break;
                }

                SimpleFeature feature = iterator.next();
                ObjectNode featureNode = toFeatureNode(feature, sourceCrs);
                if (featureNode != null) {
                    outputFeatures.add(featureNode);
                    count++;
                }
            }
        } finally {
            store.dispose();
        }

        return buildCollection(outputFeatures, sourceName, truncated);
    }

    /**
     * Convert any ogr2ogr-supported vector format to GeoJSON in-memory.
     * Works for: MapInfo TAB, DXF, KML, KMZ, GeoPackage, GML, GPX, CSV...
     *
     * For MapInfo TAB: validates that companion files (.DAT, .MAP) are present
     * and returns a clear error listing exactly which files are missing.
     *
     * For DXF / formats without a defined CRS: falls back to conversion without
     * -t_srs reprojection if the first attempt fails.
     */
    private Map<String, Object> previewViaOgr(Path inputFile, String sourceName) throws IOException {
        String name = inputFile.getFileName().toString().toLowerCase(Locale.ROOT);

        // ── MapInfo TAB: validate companion files BEFORE calling ogr2ogr
        if (name.endsWith(".tab")) {
            validateMapInfoCompanions(inputFile);
        }

        String ogr2ogr = findOgr2Ogr();
        if (ogr2ogr == null) {
            throw new InvalidImportException(
                    "GDAL/ogr2ogr est introuvable sur ce serveur. "
                  + "Installez OSGeo4W ou QGIS, ou exportez en GeoJSON / Shapefile depuis QGIS."
            );
        }

        String projData = findProjData(ogr2ogr);
        Path geojsonOut = inputFile.getParent().resolve("preview_" + System.currentTimeMillis() + ".geojson");

        // Build base command (without -t_srs for first attempt on no-CRS formats)
        List<String> baseCmd = new java.util.ArrayList<>();
        baseCmd.add(ogr2ogr);
        if (projData != null) {
            baseCmd.add("--config");
            baseCmd.add("PROJ_DATA");
            baseCmd.add(projData);
        }
        baseCmd.addAll(List.of(
                "-f", "GeoJSON",
                geojsonOut.toAbsolutePath().toString(),
                inputFile.toAbsolutePath().toString(),
                "-lco", "COORDINATE_PRECISION=15"
        ));

        // First attempt: WITH reprojection to WGS84
        List<String> cmdWithSrs = new java.util.ArrayList<>(baseCmd);
        cmdWithSrs.add("-t_srs");
        cmdWithSrs.add("EPSG:4326");

        java.util.Map<String, String> env = new java.util.HashMap<>();
        if (projData != null) {
            env.put("PROJ_DATA", projData);
            env.put("PROJ_LIB",  projData);
        }

        String firstOutput = runOgr2Ogr(cmdWithSrs, env);
        if (firstOutput == null && Files.exists(geojsonOut)) {
            // Success with reprojection
            try {
                return previewGeoJson(Files.readString(geojsonOut), sourceName);
            } finally {
                Files.deleteIfExists(geojsonOut);
            }
        }

        // Second attempt: WITHOUT -t_srs (for DXF / files without defined CRS)
        // Only if it looks like a CRS problem
        boolean looksLikeCrsError = firstOutput != null && (
                firstOutput.contains("Cannot transform coordinates") ||
                firstOutput.contains("Failed to process SRS") ||
                firstOutput.contains("proj_create") ||
                firstOutput.contains("No source CRS") ||
                firstOutput.contains("no_CRS") ||
                firstOutput.contains("coordinate system is not set") ||
                name.endsWith(".dxf")   // DXF almost never has CRS metadata
        );

        Files.deleteIfExists(geojsonOut); // clean up any partial output

        if (looksLikeCrsError) {
            log.info("Premier essai ogr2ogr échoué (CRS?), retentative sans -t_srs pour {}", inputFile.getFileName());
            String secondOutput = runOgr2Ogr(new java.util.ArrayList<>(baseCmd), env);
            if (secondOutput == null && Files.exists(geojsonOut)) {
                try {
                    return previewGeoJson(Files.readString(geojsonOut), sourceName);
                } finally {
                    Files.deleteIfExists(geojsonOut);
                }
            }
            Files.deleteIfExists(geojsonOut);
            throw new InvalidImportException(
                "Conversion échouée pour " + inputFile.getFileName() + " (sans reprojection): " + secondOutput
            );
        }

        throw new InvalidImportException(
            "Conversion échouée pour " + inputFile.getFileName() + ": " + firstOutput
        );
    }

    /**
     * Runs an ogr2ogr command and returns null on success, or the process output on failure.
     */
    private String runOgr2Ogr(List<String> cmd, java.util.Map<String, String> extraEnv) {
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            pb.environment().putAll(extraEnv);
            Process process = pb.start();
            String output = new String(process.getInputStream().readAllBytes());
            int exitCode = process.waitFor();
            return (exitCode == 0) ? null : output;
        } catch (Exception ex) {
            return ex.getMessage();
        }
    }

    /**
     * Parses a MapInfo .TAB file (plain ASCII) to determine if companion files
     * (.DAT, .MAP) are required and whether they exist in the same directory.
     * Throws a clear, actionable error if required companions are missing.
     */
    private void validateMapInfoCompanions(Path tabFile) throws IOException {
        String content;
        try {
            content = Files.readString(tabFile, java.nio.charset.Charset.forName("ISO-8859-1"));
        } catch (Exception e) {
            content = Files.readString(tabFile); // fallback to UTF-8
        }

        String upper = content.toUpperCase(Locale.ROOT);

        // Linked/SQL/Raster TAB files don't need .DAT/.MAP
        if (upper.contains("TYPE LINKED") || upper.contains("TYPE \"LINKED\"")
         || upper.contains("TYPE RASTER")  || upper.contains("TYPE \"RASTER\"")
         || upper.contains("TYPE ACCESS")  || upper.contains("TYPE \"ACCESS\"")) {
            log.info("TAB '{}' est une table liée/raster — pas de fichiers compagnons requis", tabFile.getFileName());
            return; // ogr2ogr will try anyway; let it fail with its own message
        }

        // Only NATIVE tables need companion files
        if (!upper.contains("TYPE NATIVE") && !upper.contains("TYPE \"NATIVE\"")) {
            return; // Unknown type — let ogr2ogr try
        }

        // Extract the base filename referenced inside the TAB
        // e.g.:  File "Titres"   or   File "subdir/Titres"
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("File\\s+\"([^\"]+)\"", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(content);
        String baseName = m.find()
                ? java.nio.file.Paths.get(m.group(1)).getFileName().toString()
                : tabFile.getFileName().toString().replaceFirst("\\.[^.]+$", "");

        Path dir = tabFile.getParent();
        List<String> missing = new java.util.ArrayList<>();

        if (!fileExistsCaseInsensitive(dir, baseName + ".dat")) missing.add(baseName + ".DAT");
        if (!fileExistsCaseInsensitive(dir, baseName + ".map")) missing.add(baseName + ".MAP");

        if (!missing.isEmpty()) {
            throw new InvalidImportException(
                "Fichiers MapInfo manquants pour « " + tabFile.getFileName() + " » : "
                + String.join(", ", missing) + ". "
                + "Sélectionnez TOUS les fichiers ensemble : "
                + baseName + ".TAB  +  " + baseName + ".DAT  +  "
                + baseName + ".MAP  +  " + baseName + ".ID"
            );
        }
    }

    /** Case-insensitive check for a file in a directory. */
    private boolean fileExistsCaseInsensitive(Path dir, String filename) {
        try (java.util.stream.Stream<Path> entries = Files.list(dir)) {
            return entries.anyMatch(p ->
                p.getFileName().toString().equalsIgnoreCase(filename));
        } catch (IOException e) {
            return false;
        }
    }

    /** Returns true for filename extensions supported via ogr2ogr. */
    private boolean isOgrFormat(String name) {
        return name.endsWith(".tab")
            || name.endsWith(".dxf")
            || name.endsWith(".kml")
            || name.endsWith(".kmz")
            || name.endsWith(".gpkg")
            || name.endsWith(".gml")
            || name.endsWith(".gpx")
            || name.endsWith(".csv");
    }


    private String findOgr2Ogr() {
        List<String> candidates = List.of(
                "ogr2ogr",
                "C:\\OSGeo4W\\bin\\ogr2ogr.exe",
                "C:\\OSGeo4W64\\bin\\ogr2ogr.exe",
                "C:\\Program Files\\GDAL\\ogr2ogr.exe",
                "C:\\Program Files\\QGIS 3.40\\bin\\ogr2ogr.exe",
                "C:\\Program Files\\QGIS 3.38\\bin\\ogr2ogr.exe",
                "C:\\Program Files\\QGIS 3.36\\bin\\ogr2ogr.exe",
                "C:\\Program Files\\QGIS 3.34\\bin\\ogr2ogr.exe"
        );

        for (String candidate : candidates) {
            try {
                Process process = new ProcessBuilder(candidate, "--version").start();
                if (process.waitFor() == 0) {
                    log.info("ogr2ogr trouvé: {}", candidate);
                    return candidate;
                }
            } catch (Exception ignored) {
                // try next candidate
            }
        }
        return null;
    }

    /**
     * Detect the PROJ data directory (where proj.db is located).
     * Intentionally SKIPS the PostgreSQL/PostGIS proj.db which ships an old
     * DATABASE.LAYOUT.VERSION.MINOR that is incompatible with modern GDAL.
     * The OSGeo4W proj.db (~9.8 MB) is used instead.
     */
    private String findProjData(String ogr2ogrPath) {
        // Build priority-ordered list: binary-relative path first, then known locations.
        List<String> candidates = new java.util.ArrayList<>();

        // 1. Infer from the ogr2ogr binary: <root>/bin/ogr2ogr.exe → <root>/share/proj
        if (!"ogr2ogr".equals(ogr2ogrPath)) {
            java.io.File ogrFile = new java.io.File(ogr2ogrPath);
            java.io.File binDir  = ogrFile.getParentFile();
            if (binDir != null) {
                java.io.File root = binDir.getParentFile();
                if (root != null) {
                    candidates.add(new java.io.File(root, "share\\proj").getAbsolutePath());
                    candidates.add(new java.io.File(root, "share/proj").getAbsolutePath());
                }
            }
        }

        // 2. Well-known OSGeo4W / QGIS / standalone GDAL paths (PostgreSQL excluded)
        candidates.addAll(List.of(
                "C:\\OSGeo4W\\share\\proj",
                "C:\\OSGeo4W64\\share\\proj",
                "C:\\Program Files\\GDAL\\projlib",
                "C:\\Program Files\\QGIS 3.40\\share\\proj",
                "C:\\Program Files\\QGIS 3.38\\share\\proj",
                "C:\\Program Files\\QGIS 3.36\\share\\proj",
                "C:\\Program Files\\QGIS 3.34\\share\\proj",
                "C:\\Program Files\\QGIS 3.32\\share\\proj"
        ));

        // 3. Environment variables — checked AFTER known-good paths to avoid PostgreSQL override
        String envProjData = System.getenv("PROJ_DATA");
        if (envProjData != null) candidates.add(envProjData);
        String envProjLib = System.getenv("PROJ_LIB");
        if (envProjLib != null) candidates.add(envProjLib);

        for (String path : candidates) {
            if (isValidProjDataDir(path)) {
                log.info("PROJ_DATA valide sélectionné: {}", path);
                return path;
            }
        }

        log.warn("Aucun répertoire PROJ_DATA valide trouvé. ogr2ogr risque d'échouer sur les CRS complexes.");
        return null;
    }

    /**
     * Validates a PROJ data directory:
     * - Directory must exist and contain proj.db
     * - proj.db must be >= 8 MB (modern PROJ 9.x = ~9.8 MB; PostgreSQL/PostGIS = ~7.5 MB and too old)
     * - Path must NOT come from a PostgreSQL/PostGIS installation
     */
    private boolean isValidProjDataDir(String path) {
        if (path == null || path.isBlank()) return false;

        // Reject PostgreSQL/PostGIS paths — their proj.db is incompatible with modern GDAL
        String normalized = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (normalized.contains("postgresql") || normalized.contains("postgis")) {
            log.debug("PROJ_DATA ignoré (PostgreSQL/PostGIS incompatible): {}", path);
            return false;
        }

        java.io.File dir   = new java.io.File(path);
        java.io.File projDb = new java.io.File(dir, "proj.db");
        if (!projDb.isFile()) return false;

        // Modern PROJ 9.x proj.db >= 8 MB; old PostGIS-bundled one is ~7.5 MB
        long sizeMb = projDb.length() / (1024L * 1024L);
        if (sizeMb < 8) {
            log.debug("PROJ_DATA ignoré (proj.db trop petit = {} MB): {}", sizeMb, path);
            return false;
        }

        return true;
    }

    private ObjectNode toFeatureNode(SimpleFeature feature, CoordinateReferenceSystem sourceCrs) {
        Object value = feature.getDefaultGeometry();
        if (!(value instanceof Geometry geometry) || geometry.isEmpty()) {
            return null;
        }

        try {
            Geometry wgs84 = transformToWgs84(geometry, sourceCrs);
            ObjectNode properties = objectMapper.createObjectNode();
            SimpleFeatureType type = feature.getFeatureType();

            for (int i = 0; i < type.getAttributeCount(); i++) {
                if (type.getDescriptor(i).getLocalName().equals(type.getGeometryDescriptor().getLocalName())) {
                    continue;
                }
                Object attr = feature.getAttribute(i);
                if (attr != null) {
                    properties.put(type.getDescriptor(i).getLocalName(), String.valueOf(attr));
                }
            }

            ObjectNode featureNode = objectMapper.createObjectNode();
            featureNode.put("type", "Feature");
            featureNode.set("properties", properties);
            featureNode.set("geometry", geometryToJson(wgs84));
            return featureNode;
        } catch (Exception ex) {
            log.debug("Feature ignorée: {}", ex.getMessage());
            return null;
        }
    }

    private JsonNode geometryToJson(Geometry geometry) throws IOException {
        StringWriter writer = new StringWriter();
        GEOMETRY_JSON.write(geometry, writer);
        return objectMapper.readTree(writer.toString());
    }

    private Geometry transformToWgs84(Geometry geometry, CoordinateReferenceSystem sourceCrs) throws Exception {
        if (sourceCrs == null) {
            return geometry;
        }
        return JTS.transform(geometry, CRS.findMathTransform(sourceCrs, WGS84, true));
    }

    private Map<String, Object> buildCollection(ArrayNode features, String sourceName, boolean truncated) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "FeatureCollection");
        payload.put("features", features);
        payload.put("source", sourceName);
        payload.put("truncated", truncated);
        payload.put("count", features.size());
        return payload;
    }

    private boolean isPreviewable(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".geojson") || name.endsWith(".json")
            || name.endsWith(".shp")
            || isOgrFormat(name);
    }

    private int previewPriority(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".geojson") || name.endsWith(".json")) return 0;
        if (name.endsWith(".shp"))   return 1;
        if (name.endsWith(".tab"))   return 2;
        if (name.endsWith(".gpkg"))  return 3;
        if (name.endsWith(".kml"))   return 4;
        if (name.endsWith(".kmz"))   return 5;
        if (name.endsWith(".gml"))   return 6;
        if (name.endsWith(".gpx"))   return 7;
        if (name.endsWith(".dxf"))   return 8;
        if (name.endsWith(".csv"))   return 9;
        return 99;
    }

    private void unzip(java.io.InputStream inputStream, Path targetDir) throws IOException {
        try (ZipInputStream zipInputStream = new ZipInputStream(inputStream)) {
            ZipEntry entry;
            while ((entry = zipInputStream.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                Path target = targetDir.resolve(sanitizeFilename(Path.of(entry.getName()).getFileName().toString()));
                Files.createDirectories(target.getParent() != null ? target.getParent() : targetDir);
                Files.copy(zipInputStream, target);
            }
        }
    }

    private String sanitizeFilename(String filename) {
        return filename.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private void deleteRecursively(Path path) {
        try (Stream<Path> walk = Files.walk(path)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // best effort cleanup
                }
            });
        } catch (IOException ignored) {
            // best effort cleanup
        }
    }

    private static CoordinateReferenceSystem crs(String code) {
        if (code != null && (code.equalsIgnoreCase("EPSG:4326") || code.equalsIgnoreCase("4326") || code.equalsIgnoreCase("CRS:84"))) {
            return org.geotools.referencing.crs.DefaultGeographicCRS.WGS84;
        }
        try {
            return CRS.decode(code, true);
        } catch (Exception ex) {
            log.warn("Erreur decodage CRS '{}': {}", code, ex.getMessage());
            return org.geotools.referencing.crs.DefaultGeographicCRS.WGS84;
        }
    }
}
