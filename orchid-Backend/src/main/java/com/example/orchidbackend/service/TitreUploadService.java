package com.example.orchidbackend.service;

import com.example.orchidbackend.dto.ImportResultDto;
import com.example.orchidbackend.exception.InvalidImportException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.geotools.data.FileDataStore;
import org.geotools.data.FileDataStoreFinder;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.geotools.geometry.jts.JTS;
import org.geotools.referencing.CRS;
import org.locationtech.jts.geom.Geometry;
import org.opengis.feature.simple.SimpleFeature;
import org.opengis.referencing.crs.CoordinateReferenceSystem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
@RequiredArgsConstructor
@Slf4j
public class TitreUploadService {

    private static final int BATCH_SIZE = 500;
    private static final int TARGET_SRID = 26191;
    private static final CoordinateReferenceSystem TARGET_CRS = crs("EPSG:26191");

    private final ObjectMapper objectMapper;
    private final TitreImportService titreImportService;

    @PersistenceContext
    private EntityManager entityManager;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Value("${spring.datasource.username}")
    private String datasourceUsername;

    @Value("${spring.datasource.password}")
    private String datasourcePassword;

    @Transactional
    public ImportResultDto importFile(MultipartFile file, boolean replace) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new InvalidImportException("Aucun fichier sélectionné");
        }

        String filename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "upload";
        String lower = filename.toLowerCase(Locale.ROOT);

        Path tempDir = Files.createTempDirectory("orchid-import-");
        try {
            if (lower.endsWith(".zip")) {
                unzip(file.getInputStream(), tempDir);
                return importFromDirectory(tempDir, replace);
            }

            Path target = tempDir.resolve(sanitizeFilename(filename));
            Files.copy(file.getInputStream(), target);
            return importFromPath(target, replace);
        } finally {
            deleteRecursively(tempDir);
        }
    }

    private ImportResultDto importFromDirectory(Path directory, boolean replace) throws IOException {
        try (Stream<Path> stream = Files.walk(directory)) {
            List<Path> candidates = stream
                    .filter(Files::isRegularFile)
                    .filter(this::isImportable)
                    .sorted(Comparator.comparingInt(this::importPriority))
                    .toList();

            if (candidates.isEmpty()) {
                throw new InvalidImportException(
                        "Aucune couche reconnue. Utilisez GeoJSON, Shapefile (.shp) ou MapInfo (.tab + .dat + .map + .id)"
                );
            }

            Path selected = pickBestCandidate(candidates);
            return importFromPath(selected, replace);
        }
    }

    private ImportResultDto importFromPath(Path path, boolean replace) throws IOException {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);

        if (name.endsWith(".geojson") || name.endsWith(".json")) {
            long imported = importGeoJson(Files.newInputStream(path), replace);
            return finish(imported, "GeoJSON");
        }

        if (name.endsWith(".shp")) {
            long imported = importShapefile(path, replace);
            return finish(imported, "Shapefile");
        }

        if (name.endsWith(".tab")) {
            long imported = importMapInfo(path, replace);
            return finish(imported, "MapInfo TAB");
        }

        throw new InvalidImportException("Format non supporté: " + path.getFileName());
    }

    private ImportResultDto finish(long imported, String format) {
        titreImportService.resetTotalCache();
        long total = titreImportService.countTitres();
        return new ImportResultDto(imported, total, imported + " entité(s) importée(s)", format);
    }

    private long importGeoJson(InputStream inputStream, boolean replace) throws IOException {
        JsonNode root = objectMapper.readTree(inputStream);
        JsonNode features = root.get("features");
        if (features == null || !features.isArray()) {
            throw new InvalidImportException("GeoJSON invalide: FeatureCollection attendue");
        }

        if (replace) {
            truncateTable();
        }

        int imported = 0;
        int batchCount = 0;

        for (JsonNode feature : features) {
            insertFromGeoJsonFeature(feature);
            imported++;
            batchCount++;

            if (batchCount >= BATCH_SIZE) {
                entityManager.flush();
                entityManager.clear();
                batchCount = 0;
            }
        }

        entityManager.flush();
        return imported;
    }

    private long importShapefile(Path shpFile, boolean replace) throws IOException {
        FileDataStore store = FileDataStoreFinder.getDataStore(shpFile.toFile());
        if (store == null) {
            throw new InvalidImportException("Impossible de lire le shapefile");
        }

        CoordinateReferenceSystem sourceCrs = store.getSchema().getCoordinateReferenceSystem();
        if (replace) {
            truncateTable();
        }

        long imported = 0;
        int batchCount = 0;

        try (SimpleFeatureIterator iterator = store.getFeatureSource().getFeatures().features()) {
            while (iterator.hasNext()) {
                SimpleFeature feature = iterator.next();
                insertFromSimpleFeature(feature, sourceCrs);
                imported++;
                batchCount++;

                if (batchCount >= BATCH_SIZE) {
                    entityManager.flush();
                    entityManager.clear();
                    batchCount = 0;
                }
            }
        } finally {
            store.dispose();
        }

        entityManager.flush();
        return imported;
    }

    private long importMapInfo(Path tabFile, boolean replace) throws IOException {
        long before = replace ? 0 : titreImportService.countTitres();
        if (!tryOgrImport(tabFile, replace)) {
            throw new InvalidImportException(
                    "Fichier MapInfo (.tab) : installez GDAL (ogr2ogr) ou exportez la couche en GeoJSON depuis QGIS"
            );
        }
        return titreImportService.countTitres() - before;
    }

    private boolean tryOgrImport(Path tabFile, boolean replace) throws IOException {
        String ogr2ogr = findOgr2Ogr();
        if (ogr2ogr == null) {
            return false;
        }

        if (replace) {
            truncateTable();
        }

        String pgConnection = buildPgConnectionString();
        ProcessBuilder builder = new ProcessBuilder(
                ogr2ogr,
                "-f", "PostgreSQL",
                pgConnection,
                tabFile.toAbsolutePath().toString(),
                "-nln", "titres_import",
                replace ? "-append" : "-append",
                "-lco", "GEOMETRY_NAME=geom",
                "-lco", "FID=id",
                "-t_srs", "EPSG:" + TARGET_SRID,
                "-nlt", "PROMOTE_TO_MULTI"
        );
        builder.redirectErrorStream(true);

        try {
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes());
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                log.warn("ogr2ogr échec: {}", output);
                return false;
            }
            log.info("ogr2ogr import OK: {}", output);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new InvalidImportException("Import interrompu");
        }
    }

    private String findOgr2Ogr() {
        List<String> candidates = List.of(
                "ogr2ogr",
                "C:\\OSGeo4W64\\bin\\ogr2ogr.exe",
                "C:\\OSGeo4W\\bin\\ogr2ogr.exe",
                "C:\\Program Files\\GDAL\\ogr2ogr.exe"
        );

        for (String candidate : candidates) {
            try {
                Process process = new ProcessBuilder(candidate, "--version").start();
                if (process.waitFor() == 0) {
                    return candidate;
                }
            } catch (Exception ignored) {
                // try next
            }
        }
        return null;
    }

    private String buildPgConnectionString() {
        String host = "localhost";
        String port = "5432";
        String dbName = "gateone_immo_db";

        String withoutPrefix = datasourceUrl.replace("jdbc:postgresql://", "");
        if (withoutPrefix.contains("/")) {
            String[] hostAndDb = withoutPrefix.split("/", 2);
            dbName = hostAndDb[1].split("\\?")[0];
            if (hostAndDb[0].contains(":")) {
                String[] hostPort = hostAndDb[0].split(":", 2);
                host = hostPort[0];
                port = hostPort[1];
            } else {
                host = hostAndDb[0];
            }
        }

        return "PG:host=%s port=%s dbname=%s user=%s password=%s".formatted(
                host, port, dbName, datasourceUsername, datasourcePassword
        );
    }

    private void insertFromGeoJsonFeature(JsonNode feature) {
        JsonNode geometry = feature.get("geometry");
        JsonNode properties = feature.path("properties");
        if (geometry == null || geometry.isNull()) {
            return;
        }

        int sourceSrid = detectGeoJsonSrid(geometry);
        entityManager.createNativeQuery("""
                INSERT INTO titres_import (
                    mappe, nature, num, indice, complement, type, nb_bornes,
                    surf_calc, surf_adop, consistance, titref, graphic_determination,
                    reperage, nom_affaires, geom
                ) VALUES (
                    :mappe, :nature, :num, :indice, :complement, :type, :nbBornes,
                    :surfCalc, :surfAdop, :consistance, :titref, :graphicDetermination,
                    :reperage, :nomAffaires,
                    ST_Transform(ST_SetSRID(ST_GeomFromGeoJSON(:geometry), :sourceSrid), :targetSrid)
                )
                """)
                .setParameter("mappe", textProp(properties, "Mappe", "mappe"))
                .setParameter("nature", textProp(properties, "Nature", "nature"))
                .setParameter("num", intProp(properties, "Num", "num"))
                .setParameter("indice", textProp(properties, "indice", "Indice"))
                .setParameter("complement", textProp(properties, "complement", "Complement"))
                .setParameter("type", textProp(properties, "Type", "type"))
                .setParameter("nbBornes", intProp(properties, "Nb_Bornes", "nb_bornes", "NbBornes"))
                .setParameter("surfCalc", doubleProp(properties, "Surf_Calc", "surf_calc", "surfCalc"))
                .setParameter("surfAdop", doubleProp(properties, "Surf_Adop", "surf_adop", "surfAdop"))
                .setParameter("consistance", textProp(properties, "Consistance", "consistance"))
                .setParameter("titref", textProp(properties, "Titref", "titref", "TitreF"))
                .setParameter("graphicDetermination", textProp(properties, "Graphic_determination", "graphic_determination"))
                .setParameter("reperage", textProp(properties, "Reperage", "reperage"))
                .setParameter("nomAffaires", textProp(properties, "NOM_AFFAIRES", "nom_affaires", "nomAffaires"))
                .setParameter("geometry", geometry.toString())
                .setParameter("sourceSrid", sourceSrid)
                .setParameter("targetSrid", TARGET_SRID)
                .executeUpdate();
    }

    private void insertFromSimpleFeature(SimpleFeature feature, CoordinateReferenceSystem sourceCrs) {
        Geometry geometry = (Geometry) feature.getDefaultGeometry();
        if (geometry == null) {
            return;
        }

        try {
            Geometry transformed = sourceCrs != null
                    ? JTS.transform(geometry, CRS.findMathTransform(sourceCrs, TARGET_CRS, true))
                    : geometry;

            entityManager.createNativeQuery("""
                    INSERT INTO titres_import (
                        mappe, nature, num, indice, complement, type, nb_bornes,
                        surf_calc, surf_adop, consistance, titref, graphic_determination,
                        reperage, nom_affaires, geom
                    ) VALUES (
                        :mappe, :nature, :num, :indice, :complement, :type, :nbBornes,
                        :surfCalc, :surfAdop, :consistance, :titref, :graphicDetermination,
                        :reperage, :nomAffaires,
                        ST_SetSRID(ST_GeomFromText(:wkt), :targetSrid)
                    )
                    """)
                    .setParameter("mappe", attr(feature, "Mappe", "mappe"))
                    .setParameter("nature", attr(feature, "Nature", "nature"))
                    .setParameter("num", intAttr(feature, "Num", "num"))
                    .setParameter("indice", attr(feature, "indice", "Indice"))
                    .setParameter("complement", attr(feature, "complement", "Complement"))
                    .setParameter("type", attr(feature, "Type", "type"))
                    .setParameter("nbBornes", intAttr(feature, "Nb_Bornes", "nb_bornes"))
                    .setParameter("surfCalc", doubleAttr(feature, "Surf_Calc", "surf_calc"))
                    .setParameter("surfAdop", doubleAttr(feature, "Surf_Adop", "surf_adop"))
                    .setParameter("consistance", attr(feature, "Consistance", "consistance"))
                    .setParameter("titref", attr(feature, "Titref", "titref"))
                    .setParameter("graphicDetermination", attr(feature, "Graphic_determination", "graphic_determination"))
                    .setParameter("reperage", attr(feature, "Reperage", "reperage"))
                    .setParameter("nomAffaires", attr(feature, "NOM_AFFAIRES", "nom_affaires"))
                    .setParameter("wkt", transformed.toText())
                    .setParameter("targetSrid", TARGET_SRID)
                    .executeUpdate();
        } catch (Exception ex) {
            throw new InvalidImportException("Erreur de transformation géométrique: " + ex.getMessage());
        }
    }

    private int detectGeoJsonSrid(JsonNode geometry) {
        JsonNode crs = geometry.path("crs");
        if (!crs.isMissingNode()) {
            String crsName = crs.toString();
            if (crsName.contains("26191")) {
                return TARGET_SRID;
            }
            if (crsName.contains("4326")) {
                return 4326;
            }
        }

        JsonNode coords = geometry.path("coordinates");
        double sample = firstCoordinate(coords);
        if (Math.abs(sample) <= 180) {
            return 4326;
        }
        return TARGET_SRID;
    }

    private double firstCoordinate(JsonNode coords) {
        if (coords == null || coords.isMissingNode()) {
            return 0;
        }
        if (coords.isArray()) {
            JsonNode first = coords.get(0);
            if (first != null && first.isNumber()) {
                return first.asDouble();
            }
            return firstCoordinate(first);
        }
        return 0;
    }

    private void truncateTable() {
        entityManager.createNativeQuery("TRUNCATE titres_import RESTART IDENTITY").executeUpdate();
    }

    private boolean isImportable(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".geojson")
                || name.endsWith(".json")
                || name.endsWith(".shp")
                || name.endsWith(".tab");
    }

    private int importPriority(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.contains("titres") && name.endsWith(".tab")) return 0;
        if (name.endsWith(".geojson")) return 1;
        if (name.endsWith(".shp")) return 2;
        if (name.endsWith(".tab")) return 3;
        return 4;
    }

    private Path pickBestCandidate(List<Path> candidates) {
        for (Path candidate : candidates) {
            String name = candidate.getFileName().toString().toLowerCase(Locale.ROOT);
            if (name.contains("titres")) {
                return candidate;
            }
        }
        return candidates.get(0);
    }

    private void unzip(InputStream inputStream, Path targetDir) throws IOException {
        try (ZipInputStream zipInputStream = new ZipInputStream(inputStream)) {
            ZipEntry entry;
            while ((entry = zipInputStream.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                Path outPath = targetDir.resolve(sanitizeFilename(entry.getName()));
                Files.createDirectories(outPath.getParent());
                Files.copy(zipInputStream, outPath);
            }
        }
    }

    private String sanitizeFilename(String name) {
        return name.replace("\\", "/").replaceAll("^.*[/\\\\]", "");
    }

    private void deleteRecursively(Path root) {
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ex) {
                    log.warn("Impossible de supprimer {}", path);
                }
            });
        } catch (IOException ex) {
            log.warn("Nettoyage temporaire impossible: {}", ex.getMessage());
        }
    }

    private String textProp(JsonNode props, String... keys) {
        for (String key : keys) {
            JsonNode node = props.get(key);
            if (node != null && !node.isNull()) {
                return node.asText();
            }
        }
        return null;
    }

    private Integer intProp(JsonNode props, String... keys) {
        for (String key : keys) {
            JsonNode node = props.get(key);
            if (node != null && !node.isNull() && node.isNumber()) {
                return node.asInt();
            }
        }
        return null;
    }

    private Double doubleProp(JsonNode props, String... keys) {
        for (String key : keys) {
            JsonNode node = props.get(key);
            if (node != null && !node.isNull() && node.isNumber()) {
                return node.asDouble();
            }
        }
        return null;
    }

    private String attr(SimpleFeature feature, String... names) {
        for (String name : names) {
            Object value = feature.getAttribute(name);
            if (value != null) {
                return value.toString();
            }
        }
        return null;
    }

    private Integer intAttr(SimpleFeature feature, String... names) {
        for (String name : names) {
            Object value = feature.getAttribute(name);
            if (value instanceof Number number) {
                return number.intValue();
            }
        }
        return null;
    }

    private Double doubleAttr(SimpleFeature feature, String... names) {
        for (String name : names) {
            Object value = feature.getAttribute(name);
            if (value instanceof Number number) {
                return number.doubleValue();
            }
        }
        return null;
    }

    private static CoordinateReferenceSystem crs(String code) {
        try {
            return CRS.decode(code, true);
        } catch (Exception ex) {
            throw new IllegalStateException("CRS introuvable: " + code, ex);
        }
    }
}
