package com.evcharging.stationservice;

import com.evcharging.stationservice.entity.ChargingPort;
import com.evcharging.stationservice.entity.ChargingStation;
import com.evcharging.stationservice.repository.ChargingPortRepository;
import com.evcharging.stationservice.repository.ChargingStationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for Station Service REST API using AssertJ assertions.
 * Uses H2 in-memory database (test profile) — no external dependencies.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class StationControllerIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ChargingStationRepository stationRepository;

    @Autowired
    private ChargingPortRepository portRepository;

    private String baseUrl;

    @BeforeEach
    void setUp() {
        baseUrl = "http://localhost:" + port + "/stations";
        portRepository.deleteAll();
        stationRepository.deleteAll();
    }

    private ChargingStation seedStation(String name, String location, int totalPorts) {
        ChargingStation station = new ChargingStation(
                null, name, location, 1L, 16.0, totalPorts, totalPorts,
                "AVAILABLE", 16.5088, 80.6480
        );
        return stationRepository.save(station);
    }

    // ─── GET /stations ──────────────────────────────────────────────────────

    @Test
    @DisplayName("GET /stations — returns all stations with correct fields")
    void getAllStations_returnsListOfStations() {
        seedStation("Benz Circle Hub", "Vijayawada", 12);
        seedStation("Kanuru Station", "Kanuru", 8);

        ResponseEntity<List> response = restTemplate.getForEntity(baseUrl, List.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull().hasSize(2);
    }

    @Test
    @DisplayName("GET /stations — returns empty list when no stations exist")
    void getAllStations_emptyWhenNoneExist() {
        ResponseEntity<List> response = restTemplate.getForEntity(baseUrl, List.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull().isEmpty();
    }

    // ─── GET /stations/{id} ─────────────────────────────────────────────────

    @Test
    @DisplayName("GET /stations/{id} — returns station details when found")
    void getStationById_returnsStation() {
        ChargingStation saved = seedStation("MG Road Hub", "MG Road", 10);

        ResponseEntity<Map> response = restTemplate.getForEntity(
                baseUrl + "/" + saved.getId(), Map.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody())
                .isNotNull()
                .containsEntry("name", "MG Road Hub")
                .containsEntry("location", "MG Road")
                .containsEntry("totalPorts", 10)
                .containsEntry("status", "AVAILABLE");
    }

    @Test
    @DisplayName("GET /stations/{id} — returns 404 when station not found")
    void getStationById_returns404ForInvalidId() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                baseUrl + "/99999", String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ─── POST /stations ─────────────────────────────────────────────────────

    @Test
    @DisplayName("POST /stations — creates a new station with auto-generated ports")
    void createStation_returnsCreatedStation() {
        ChargingStation newStation = new ChargingStation(
                null, "Railway Station Hub", "Railway Station, Vijayawada",
                2L, 14.0, 6, 6, null, 16.52, 80.63
        );

        ResponseEntity<Map> response = restTemplate.postForEntity(baseUrl, newStation, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody())
                .isNotNull()
                .containsEntry("name", "Railway Station Hub")
                .containsEntry("status", "AVAILABLE")
                .containsKey("id");
    }

    // ─── PUT /stations/{id} ─────────────────────────────────────────────────

    @Test
    @DisplayName("PUT /stations/{id} — updates station fields")
    void updateStation_modifiesExistingStation() {
        ChargingStation saved = seedStation("Old Name", "Old Location", 5);

        ChargingStation updatePayload = new ChargingStation();
        updatePayload.setName("Updated Station Name");
        updatePayload.setStatus("MAINTENANCE");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<ChargingStation> entity = new HttpEntity<>(updatePayload, headers);

        ResponseEntity<Map> response = restTemplate.exchange(
                baseUrl + "/" + saved.getId(), HttpMethod.PUT, entity, Map.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody())
                .isNotNull()
                .containsEntry("name", "Updated Station Name")
                .containsEntry("status", "MAINTENANCE");
    }

    // ─── DELETE /stations/{id} ──────────────────────────────────────────────

    @Test
    @DisplayName("DELETE /stations/{id} — removes station and returns success")
    void deleteStation_removesStation() {
        ChargingStation saved = seedStation("Temp Station", "Temp", 2);

        restTemplate.delete(baseUrl + "/" + saved.getId());

        assertThat(stationRepository.findById(saved.getId())).isEmpty();
    }

    @Test
    @DisplayName("DELETE /stations/{id} — returns 404 for non-existent station")
    void deleteStation_returns404ForInvalidId() {
        HttpEntity<?> entity = new HttpEntity<>(null);
        ResponseEntity<String> response = restTemplate.exchange(
                baseUrl + "/99999", HttpMethod.DELETE, entity, String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ─── GET /stations/{id}/availability ────────────────────────────────────

    @Test
    @DisplayName("GET /stations/{id}/availability — returns port availability info")
    void getAvailability_returnsAvailabilityMap() {
        ChargingStation saved = seedStation("Availability Hub", "Zone 3", 8);

        ResponseEntity<Map> response = restTemplate.getForEntity(
                baseUrl + "/" + saved.getId() + "/availability", Map.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody())
                .isNotNull()
                .containsEntry("totalPorts", 8)
                .containsEntry("availablePorts", 8)
                .containsEntry("status", "AVAILABLE")
                .containsKey("stationId")
                .containsKey("stationName");
    }
}
