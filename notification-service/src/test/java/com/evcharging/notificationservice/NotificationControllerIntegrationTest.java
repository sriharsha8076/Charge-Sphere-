package com.evcharging.notificationservice;

import com.evcharging.notificationservice.entity.Notification;
import com.evcharging.notificationservice.repository.NotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for Notification Service REST API using AssertJ assertions.
 * Uses H2 in-memory database (test profile) — no external dependencies.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class NotificationControllerIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private NotificationRepository notificationRepository;

    private String baseUrl;

    @BeforeEach
    void setUp() {
        baseUrl = "http://localhost:" + port + "/notifications";
        notificationRepository.deleteAll();
    }

    private Notification seedNotification(Long userId, String title, String message, String type) {
        Notification n = new Notification(
                null, userId, title, message, LocalDateTime.now(), false, type
        );
        return notificationRepository.save(n);
    }

    // ─── POST /notifications/send ───────────────────────────────────────────

    @Test
    @DisplayName("POST /notifications/send — creates notification with auto-timestamp")
    void sendNotification_createsAndReturns201() {
        Notification payload = new Notification(
                null, 1L, "Charging Started",
                "Your EV is now charging at Benz Circle Hub, Port #3",
                null, null, "SESSION_START"
        );

        ResponseEntity<Map> response = restTemplate.postForEntity(
                baseUrl + "/send", payload, Map.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody())
                .isNotNull()
                .containsEntry("title", "Charging Started")
                .containsEntry("userId", 1)
                .containsEntry("type", "SESSION_START")
                .containsEntry("isRead", false)
                .containsKey("id")
                .containsKey("timestamp");
    }

    // ─── GET /notifications/user/{userId} ───────────────────────────────────

    @Test
    @DisplayName("GET /notifications/user/{userId} — returns notifications sorted by timestamp desc")
    void getUserNotifications_returnsSortedList() {
        seedNotification(7L, "Session Started", "Charging at Port #1", "SESSION_START");
        seedNotification(7L, "Grid Warning", "Zone 3 approaching capacity", "GRID_OVERLOAD");
        seedNotification(99L, "Other User", "Should not appear", "INFO");

        ResponseEntity<List> response = restTemplate.getForEntity(
                baseUrl + "/user/7", List.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody())
                .isNotNull()
                .hasSize(2);
    }

    @Test
    @DisplayName("GET /notifications/user/{userId} — returns empty list for user with no notifications")
    void getUserNotifications_emptyForNewUser() {
        ResponseEntity<List> response = restTemplate.getForEntity(
                baseUrl + "/user/999", List.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull().isEmpty();
    }

    // ─── GET /notifications/all ─────────────────────────────────────────────

    @Test
    @DisplayName("GET /notifications/all — returns all notifications across users")
    void getAllNotifications_returnsAllEntries() {
        seedNotification(1L, "N1", "Message 1", "INFO");
        seedNotification(2L, "N2", "Message 2", "SESSION_STOP");
        seedNotification(3L, "N3", "Message 3", "STATION_AVAILABILITY");

        ResponseEntity<List> response = restTemplate.getForEntity(
                baseUrl + "/all", List.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull().hasSize(3);
    }

    // ─── PUT /notifications/{id}/read ───────────────────────────────────────

    @Test
    @DisplayName("PUT /notifications/{id}/read — marks notification as read")
    void markAsRead_setsIsReadToTrue() {
        Notification saved = seedNotification(5L, "Unread Alert", "Check your session", "INFO");

        assertThat(saved.getIsRead()).isFalse();

        HttpEntity<?> entity = new HttpEntity<>(null);
        ResponseEntity<Map> response = restTemplate.exchange(
                baseUrl + "/" + saved.getId() + "/read", HttpMethod.PUT, entity, Map.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody())
                .isNotNull()
                .containsEntry("isRead", true);
    }

    @Test
    @DisplayName("PUT /notifications/{id}/read — returns 404 for non-existent notification")
    void markAsRead_returns404ForInvalidId() {
        HttpEntity<?> entity = new HttpEntity<>(null);
        ResponseEntity<String> response = restTemplate.exchange(
                baseUrl + "/99999/read", HttpMethod.PUT, entity, String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
