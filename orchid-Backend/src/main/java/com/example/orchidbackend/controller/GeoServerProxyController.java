package com.example.orchidbackend.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/geoserver")
@CrossOrigin(origins = {"http://localhost:3000", "http://localhost:3001"})
public class GeoServerProxyController {

    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${app.geoserver.base-url:http://localhost:8080/geoserver}")
    private String geoServerBaseUrl;

    @GetMapping("/wms")
    public ResponseEntity<?> proxyWms(@RequestParam Map<String, String> params) {
        return proxyToGeoServer("/wms", params, MediaType.IMAGE_PNG);
    }

    @GetMapping("/wfs")
    public ResponseEntity<?> proxyWfs(@RequestParam Map<String, String> params) {
        return proxyToGeoServer("/wfs", params, MediaType.APPLICATION_JSON);
    }

    private ResponseEntity<?> proxyToGeoServer(String path, Map<String, String> params, MediaType fallbackContentType) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(geoServerBaseUrl + path);
        params.forEach(builder::queryParam);

        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setAccept(List.of(MediaType.ALL));

            ResponseEntity<byte[]> upstream = restTemplate.exchange(
                    builder.toUriString(),
                    HttpMethod.GET,
                    new HttpEntity<>(headers),
                    byte[].class
            );

            HttpHeaders responseHeaders = new HttpHeaders();
            responseHeaders.setContentType(
                    upstream.getHeaders().getContentType() != null
                            ? upstream.getHeaders().getContentType()
                            : fallbackContentType
            );

            return ResponseEntity.status(upstream.getStatusCode())
                    .headers(responseHeaders)
                    .body(upstream.getBody());
        } catch (RestClientException ex) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "error",
                            "GeoServer est inaccessible sur " + geoServerBaseUrl + ". Démarrez le service GeoServer puis réessayez."
                    ));
        }
    }
}
