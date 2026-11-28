package com.evcharging.loadbalancerservice;

import com.evcharging.loadbalancerservice.dto.AllocationResponse;
import com.evcharging.loadbalancerservice.dto.ChargingRequest;
import com.evcharging.loadbalancerservice.service.LoadBalancerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Consumer-side REST Contract & Integration Test for LoadBalancerService
 * using Spring Boot Test, MockRestServiceServer, and AssertJ assertions.
 *
 * Verifies the exact HTTP URI, method, and JSON schema contracts exchanged with:
 *   - station-service (/stations, /stations/{id}/ports/{portId}/occupy)
 *   - grid-service (/grid/zones, /grid/zones/{id}/add-load)
 *   - charging-service (/sessions/start)
 *   - notification-service (/notifications/send)
 */
@SpringBootTest(properties = {"eureka.client.enabled=false"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "services.station-service-url=http://station-service/stations",
        "services.grid-service-url=http://grid-service/grid",
        "services.charging-service-url=http://charging-service/sessions",
        "services.notification-service-url=http://notification-service/notifications"
})
class ServiceContractTest {

    @Autowired
    private LoadBalancerService loadBalancerService;

    private MockRestServiceServer mockServer;

    @BeforeEach
    void setUp() {
        // Use a plain RestTemplate bound to MockRestServiceServer so lb:// load-balancer interceptor
        // does not try to resolve service names from a live Eureka server during offline testing.
        RestTemplate plainRestTemplate = new RestTemplate();
        ReflectionTestUtils.setField(loadBalancerService, "restTemplate", plainRestTemplate);
        mockServer = MockRestServiceServer.createServer(plainRestTemplate);
    }

    @Test
    @DisplayName("Contract: selectOptimalStation honors Station & Grid JSON schemas and selects lowest load score")
    void contract_selectOptimalStation_honorsProviderSchemas() {
        String stationsContractJson = """
            [
              {
                "id": 1,
                "name": "Benz Circle EV Hub",
                "location": "Vijayawada",
                "gridZoneId": 1,
                "pricePerKwh": 16.0,
                "totalPorts": 4,
                "availablePorts": 2,
                "status": "AVAILABLE",
                "ports": [{"id": 11, "portNumber": 1, "status": "AVAILABLE"}]
              },
              {
                "id": 2,
                "name": "Kanuru Fast Charge",
                "location": "Kanuru",
                "gridZoneId": 2,
                "pricePerKwh": 14.0,
                "totalPorts": 4,
                "availablePorts": 3,
                "status": "AVAILABLE",
                "ports": [{"id": 21, "portNumber": 1, "status": "AVAILABLE"}]
              }
            ]
            """;

        String gridZonesContractJson = """
            [
              {"id": 1, "zoneName": "Benz Circle Zone", "currentLoadKw": 420.0, "maxCapacityKw": 500.0, "status": "HIGH_LOAD"},
              {"id": 2, "zoneName": "Kanuru Zone",      "currentLoadKw": 100.0, "maxCapacityKw": 500.0, "status": "NORMAL"}
            ]
            """;

        mockServer.expect(requestTo("http://station-service/stations"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(stationsContractJson, MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo("http://grid-service/grid/zones"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(gridZonesContractJson, MediaType.APPLICATION_JSON));

        ChargingRequest req = new ChargingRequest();
        req.setUserId(1L);
        req.setRequiredEnergyKwh(20.0);

        AllocationResponse response = loadBalancerService.selectOptimalStation(req);

        mockServer.verify();
        assertThat(response.getStatus()).isEqualTo("SUCCESS");
        assertThat(response.getRecommendedStation()).isNotNull();
        assertThat(response.getRecommendedStation().getId()).isEqualTo(2L);
        assertThat(response.getRecommendedStation().getGridZoneName()).isEqualTo("Kanuru Zone");
        assertThat(response.getRecommendedStation().getSelectedPortId()).isEqualTo(21L);
        assertThat(response.getRecommendedStation().getEstimatedCost()).isEqualTo(280.0);
        assertThat(response.getAlternativeStations()).hasSize(1);
    }

    @Test
    @DisplayName("Contract: confirmAndAllocate orchestrates station, port, grid load, session start & notification")
    void contract_confirmAndAllocate_orchestratesAllServices() {
        String stationDetailJson = """
            {
              "id": 2,
              "name": "Kanuru Fast Charge",
              "location": "Kanuru",
              "gridZoneId": 2,
              "pricePerKwh": 14.0,
              "totalPorts": 4,
              "availablePorts": 3,
              "status": "AVAILABLE"
            }
            """;

        mockServer.expect(requestTo("http://station-service/stations/2"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(stationDetailJson, MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo("http://station-service/stations/2/ports/21/occupy"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo("http://grid-service/grid/zones/2/add-load"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.kw").value(50.0))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo("http://charging-service/sessions/start"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.userId").value(3))
                .andExpect(jsonPath("$.stationId").value(2))
                .andExpect(jsonPath("$.portId").value(21))
                .andRespond(withSuccess("{\"id\": 55, \"status\": \"ACTIVE\"}", MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo("http://notification-service/notifications/send"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.userId").value(3))
                .andExpect(jsonPath("$.type").value("SESSION_START"))
                .andRespond(withSuccess("{\"id\": 10}", MediaType.APPLICATION_JSON));

        AllocationResponse response = loadBalancerService.confirmAndAllocate(3L, 2L, 21L, 25.0);

        mockServer.verify();
        assertThat(response.getStatus()).isEqualTo("SUCCESS");
        assertThat(response.getSessionId()).isEqualTo(55L);
        assertThat(response.getEstimatedCost()).isEqualTo(350.0);
    }
}
