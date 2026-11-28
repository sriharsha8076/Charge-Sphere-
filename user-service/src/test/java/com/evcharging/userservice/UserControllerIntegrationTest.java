package com.evcharging.userservice;

import com.evcharging.userservice.entity.User;
import com.evcharging.userservice.entity.Vehicle;
import com.evcharging.userservice.repository.UserRepository;
import com.evcharging.userservice.repository.VehicleRepository;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Integration tests for User Service REST API using AssertJ assertions.
 * Tests the full registration → login → profile → vehicle lifecycle.
 * Uses H2 in-memory database (test profile).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class UserControllerIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private VehicleRepository vehicleRepository;

    @MockBean
    private JavaMailSender mailSender;

    private String baseUrl;

    @BeforeEach
    void setUp() {
        baseUrl = "http://localhost:" + port + "/users";
        vehicleRepository.deleteAll();
        userRepository.deleteAll();
        when(mailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage((Session) null));
    }

    // ─── Registration ───────────────────────────────────────────────────────

    @Test
    @DisplayName("POST /users/register — rejects registration with short password")
    void register_rejectShortPassword() {
        Map<String, String> payload = Map.of(
                "username", "shortpw",
                "email", "short@test.com",
                "password", "123",
                "fullName", "Short Password User"
        );

        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl + "/register", payload, String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsIgnoringCase("password");
    }

    @Test
    @DisplayName("POST /users/register — rejects duplicate username")
    void register_rejectDuplicateUsername() {
        // Seed a user directly
        User existing = new User();
        existing.setUsername("dupeuser");
        existing.setEmail("original@test.com");
        existing.setPassword("$2a$10$dummyhash");
        existing.setFullName("Original");
        existing.setRole("ROLE_USER");
        userRepository.save(existing);

        Map<String, String> payload = Map.of(
                "username", "dupeuser",
                "email", "another@test.com",
                "password", "password123",
                "fullName", "Duplicate User"
        );

        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl + "/register", payload, String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsIgnoringCase("username");
    }

    @Test
    @DisplayName("POST /users/register — rejects duplicate email")
    void register_rejectDuplicateEmail() {
        User existing = new User();
        existing.setUsername("firstuser");
        existing.setEmail("taken@test.com");
        existing.setPassword("$2a$10$dummyhash");
        existing.setFullName("First User");
        existing.setRole("ROLE_USER");
        userRepository.save(existing);

        Map<String, String> payload = Map.of(
                "username", "seconduser",
                "email", "taken@test.com",
                "password", "password123",
                "fullName", "Second User"
        );

        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl + "/register", payload, String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsIgnoringCase("email");
    }

    @Test
    @DisplayName("POST /users/send-otp & /users/register — full OTP registration and login flow")
    void sendOtpAndRegister_fullEndToEndFlow() throws Exception {
        // 1. Request OTP
        ResponseEntity<Map> otpResp = restTemplate.postForEntity(
                baseUrl + "/send-otp", Map.of("email", "otpuser@test.com"), Map.class
        );
        assertThat(otpResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(otpResp.getBody()).containsKey("message");

        // Extract 6-digit OTP from captured MimeMessage subject
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());
        String subject = captor.getValue().getSubject();
        Matcher matcher = Pattern.compile("\\b(\\d{6})\\b").matcher(subject);
        assertThat(matcher.find()).isTrue();
        String otpCode = matcher.group(1);

        // 2. Register with valid OTP
        Map<String, String> registerPayload = Map.of(
                "username", "otpuser",
                "email", "otpuser@test.com",
                "password", "password123",
                "fullName", "OTP Verified User",
                "otp", otpCode
        );
        ResponseEntity<Map> regResp = restTemplate.postForEntity(
                baseUrl + "/register", registerPayload, Map.class
        );
        assertThat(regResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(regResp.getBody())
                .isNotNull()
                .containsEntry("username", "otpuser")
                .containsEntry("role", "ROLE_USER")
                .containsKey("token");

        // 3. Verify auto-created default vehicle
        Number userId = (Number) regResp.getBody().get("id");
        assertThat(vehicleRepository.findByUserId(userId.longValue())).hasSize(1);

        // 4. Login with the newly registered credentials
        ResponseEntity<Map> loginResp = restTemplate.postForEntity(
                baseUrl + "/login",
                Map.of("username", "otpuser", "password", "password123"),
                Map.class
        );
        assertThat(loginResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(loginResp.getBody()).containsKey("token");
    }

    @Test
    @DisplayName("POST /users/register — rejects invalid OTP code")
    void register_rejectInvalidOtp() {
        Map<String, String> payload = Map.of(
                "username", "badotpuser",
                "email", "badotp@test.com",
                "password", "password123",
                "fullName", "Bad OTP User",
                "otp", "000000"
        );

        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl + "/register", payload, String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsIgnoringCase("OTP");
    }

    // ─── Login ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("POST /users/login — returns 401 for wrong password")
    void login_wrongPassword() {
        Map<String, String> payload = Map.of(
                "username", "nonexistent",
                "password", "wrongpassword"
        );

        ResponseEntity<String> response = restTemplate.postForEntity(
                baseUrl + "/login", payload, String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ─── Profile ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("GET /users/{id} — returns 404 for non-existent user")
    void getProfile_returns404() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                baseUrl + "/99999", String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ─── Vehicle Management ─────────────────────────────────────────────────

    @Test
    @DisplayName("GET /users/{userId}/vehicles — returns empty list for user with no vehicles")
    void getVehicles_emptyForNewUser() {
        User user = new User();
        user.setUsername("novehicle");
        user.setEmail("novehicle@test.com");
        user.setPassword("$2a$10$dummyhash");
        user.setFullName("No Vehicle User");
        user.setRole("ROLE_USER");
        User saved = userRepository.save(user);

        ResponseEntity<List> response = restTemplate.getForEntity(
                baseUrl + "/" + saved.getId() + "/vehicles", List.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull().isEmpty();
    }

    @Test
    @DisplayName("POST /users/{userId}/vehicles — adds vehicle to user's fleet")
    void addVehicle_createsVehicle() {
        User user = new User();
        user.setUsername("evdriver");
        user.setEmail("evdriver@test.com");
        user.setPassword("$2a$10$dummyhash");
        user.setFullName("EV Driver");
        user.setRole("ROLE_USER");
        User saved = userRepository.save(user);

        Map<String, Object> vehiclePayload = Map.of(
                "model", "BYD Atto 3",
                "batteryCapacityKwh", 60.48,
                "registrationNumber", "AP16 BQ 1234"
        );

        ResponseEntity<Map> response = restTemplate.postForEntity(
                baseUrl + "/" + saved.getId() + "/vehicles", vehiclePayload, Map.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody())
                .isNotNull()
                .containsEntry("model", "BYD Atto 3")
                .containsKey("id");

        // Verify persisted in DB
        List<Vehicle> vehicles = vehicleRepository.findByUserId(saved.getId());
        assertThat(vehicles).hasSize(1);
        assertThat(vehicles.get(0).getModel()).isEqualTo("BYD Atto 3");
    }

    // ─── User Count ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("GET /users/count — returns correct count of registered users")
    void getUserCount_returnsAccurateCount() {
        for (int i = 0; i < 3; i++) {
            User u = new User();
            u.setUsername("countuser" + i);
            u.setEmail("count" + i + "@test.com");
            u.setPassword("$2a$10$dummyhash");
            u.setFullName("Count User " + i);
            u.setRole("ROLE_USER");
            userRepository.save(u);
        }

        ResponseEntity<Long> response = restTemplate.getForEntity(
                baseUrl + "/count", Long.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(3L);
    }
}
