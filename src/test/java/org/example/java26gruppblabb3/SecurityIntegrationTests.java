package org.example.java26gruppblabb3;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:security;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class SecurityIntegrationTests {
    private static final String VALID_BOUNDARY = "[{\"lat\":59.32,\"lng\":18.06},{\"lat\":59.32,\"lng\":18.07},"
            + "{\"lat\":59.33,\"lng\":18.07},{\"lat\":59.33,\"lng\":18.06},"
            + "{\"lat\":59.32,\"lng\":18.06}]";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TestUserSeeder testUserSeeder;

    @BeforeEach
    void clearOrders() {
        jdbcTemplate.update("DELETE FROM snow_clearer_verification");
        jdbcTemplate.update("DELETE FROM snow_order_photo");
        jdbcTemplate.update("DELETE FROM snow_order");
    }

    @Test
    void allSeededRolesUseTheSameLoginFormAndReceiveTheirRoleInSession() throws Exception {
        login(TestUserSeeder.USER_USERNAME, TestUserSeeder.USER_PASSWORD, "USER");
        login(TestUserSeeder.CLEARER_USERNAME, TestUserSeeder.CLEARER_PASSWORD, "CLEARER");
        login(TestUserSeeder.ADMIN_USERNAME, TestUserSeeder.ADMIN_PASSWORD, "ADMIN");

        mockMvc.perform(formLogin()
                        .user(TestUserSeeder.USER_USERNAME)
                        .password("incorrect-password"))
                .andExpect(unauthenticated())
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void sessionReturnsCsrfTokenAndLogoutRequiresIt() throws Exception {
        MockHttpSession session = login(TestUserSeeder.USER_USERNAME, TestUserSeeder.USER_PASSWORD, "USER");
        MvcResult sessionResult = mockMvc.perform(get("/api/session").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.csrfToken").isNotEmpty())
                .andReturn();
        JsonNode sessionDetails = objectMapper.readTree(sessionResult.getResponse().getContentAsString());
        String csrfToken = sessionDetails.get("csrfToken").asText();
        String csrfHeaderName = sessionDetails.get("csrfHeaderName").asText();

        mockMvc.perform(post("/logout").session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/logout").session(session).header(csrfHeaderName, csrfToken))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/api/session"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(false));
    }

    @Test
    void bothRolesCanUseOrderEndpointsAndUnsafeCallsRequireCsrf() throws Exception {
        MockHttpSession userSession = login(TestUserSeeder.USER_USERNAME, TestUserSeeder.USER_PASSWORD, "USER");
        MockHttpSession clearerSession = login(TestUserSeeder.CLEARER_USERNAME,
                TestUserSeeder.CLEARER_PASSWORD, "CLEARER");

        mockMvc.perform(get("/api/orders"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/orders").session(userSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(post("/api/orders").session(userSession))
                .andExpect(status().isForbidden());

        mockMvc.perform(createOrder().session(userSession))
                .andExpect(status().isForbidden());
        MvcResult created = mockMvc.perform(createOrder().session(userSession).with(csrf()))
                .andExpect(status().isCreated())
                .andReturn();
        String orderId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(get("/api/orders").session(clearerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(orderId));
        mockMvc.perform(get("/api/orders/{orderId}", orderId).session(clearerSession))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/orders/{orderId}", orderId).session(userSession))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/orders/{orderId}/claim", orderId)
                        .session(userSession)
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"clearerName\":\"A Clearer\",\"clearerContact\":\"clearer@example.test\"}"))
                .andExpect(status().isForbidden());
        approveClearerInDatabase();
        mockMvc.perform(post("/api/orders/{orderId}/claim", orderId)
                        .session(clearerSession)
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"clearerName\":\"A Clearer\",\"clearerContact\":\"clearer@example.test\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/unmapped").session(clearerSession))
                .andExpect(status().isForbidden());
    }

    @Test
    void bothRolesCanCreateRequestsAndRegularUsersOnlySeeTheirOwnRequests() throws Exception {
        MockHttpSession userSession = login(TestUserSeeder.USER_USERNAME, TestUserSeeder.USER_PASSWORD, "USER");
        MockHttpSession clearerSession = login(TestUserSeeder.CLEARER_USERNAME,
                TestUserSeeder.CLEARER_PASSWORD, "CLEARER");

        String userOrderId = createOrderId(createOrder("Snow User")
                .session(userSession)
                .with(csrf()));
        String clearerOrderId = createOrderId(createOrder("Snow Clearer")
                .with(user(TestUserSeeder.CLEARER_USERNAME).roles("CLEARER"))
                .with(csrf()));

        mockMvc.perform(get("/api/orders").session(userSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(userOrderId))
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get("/api/orders").session(clearerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(org.hamcrest.Matchers.hasItems(userOrderId, clearerOrderId)));
        approveClearerInDatabase();
        mockMvc.perform(post("/api/orders/{orderId}/claim", userOrderId)
                        .session(clearerSession)
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"clearerName\":\"A Clearer\",\"clearerContact\":\"clearer@example.test\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/orders").session(userSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(userOrderId))
                .andExpect(jsonPath("$[0].status").value("CLAIMED"))
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get("/api/orders").session(clearerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(clearerOrderId))
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get("/api/orders/{orderId}", userOrderId).session(userSession))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/orders/{orderId}", clearerOrderId).session(userSession))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/orders/{orderId}", userOrderId).session(clearerSession))
                .andExpect(status().isOk());
    }

    @Test
    void clearersMustApplyAndBeApprovedBeforeClaimingJobs() throws Exception {
        MockHttpSession userSession = login(TestUserSeeder.USER_USERNAME, TestUserSeeder.USER_PASSWORD, "USER");
        MockHttpSession clearerSession = login(TestUserSeeder.CLEARER_USERNAME,
                TestUserSeeder.CLEARER_PASSWORD, "CLEARER");
        MockHttpSession adminSession = login(TestUserSeeder.ADMIN_USERNAME, TestUserSeeder.ADMIN_PASSWORD, "ADMIN");
        String orderId = createOrderId(createOrder().session(userSession).with(csrf()));
        String application = "{\"applicantName\":\"Alex Clearer\",\"contact\":\"alex@example.test\","
                + "\"experience\":\"Several winters of residential snow clearing experience.\"}";
        String claim = "{\"clearerName\":\"Alex Clearer\",\"clearerContact\":\"alex@example.test\"}";

        mockMvc.perform(get("/api/clearer/verification").session(userSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/clearer/verification").session(clearerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(false))
                .andExpect(jsonPath("$.application").value(org.hamcrest.Matchers.nullValue()));
        mockMvc.perform(post("/api/clearer/verification").session(clearerSession)
                        .contentType("application/json").content(application))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/clearer/verification").session(clearerSession).with(csrf())
                        .contentType("application/json").content("{\"applicantName\":\"\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/clearer/verification").session(clearerSession).with(csrf())
                        .contentType("application/json").content(application))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.verified").value(false))
                .andExpect(jsonPath("$.application.status").value("PENDING"));
        mockMvc.perform(post("/api/clearer/verification").session(clearerSession).with(csrf())
                        .contentType("application/json").content(application))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/orders/{orderId}/claim", orderId).session(clearerSession).with(csrf())
                        .contentType("application/json").content(claim))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/admin/verification-applications").session(userSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/verification-applications").session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].username").value(TestUserSeeder.CLEARER_USERNAME))
                .andExpect(jsonPath("$[0].experience").value("Several winters of residential snow clearing experience."));
        mockMvc.perform(post("/api/admin/verification-applications/{username}/approve",
                        TestUserSeeder.CLEARER_USERNAME).session(adminSession)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/verification-applications/{username}/approve",
                        TestUserSeeder.CLEARER_USERNAME).session(adminSession).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.reviewedBy").value(TestUserSeeder.ADMIN_USERNAME))
                .andExpect(jsonPath("$.reviewedAt").isNotEmpty());
        mockMvc.perform(post("/api/admin/verification-applications/{username}/approve",
                        TestUserSeeder.CLEARER_USERNAME).session(adminSession).with(csrf()))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/clearer/verification").session(clearerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(true));
        mockMvc.perform(post("/api/orders/{orderId}/claim", orderId).session(clearerSession).with(csrf())
                        .contentType("application/json").content(claim))
                .andExpect(status().isOk());
    }

    @Test
    void seedingIsIdempotentAndDoesNotReplaceExistingCredentials() {
        Map<String, Object> initialUser = jdbcTemplate.queryForMap(
                "SELECT password_hash, role_name FROM app_user WHERE username = ?", TestUserSeeder.USER_USERNAME);
        Map<String, Object> initialClearer = jdbcTemplate.queryForMap(
                "SELECT password_hash, role_name FROM app_user WHERE username = ?", TestUserSeeder.CLEARER_USERNAME);
        Map<String, Object> initialAdmin = jdbcTemplate.queryForMap(
                "SELECT password_hash, role_name FROM app_user WHERE username = ?", TestUserSeeder.ADMIN_USERNAME);

        testUserSeeder.seedUsers();

        assertEquals(initialUser, jdbcTemplate.queryForMap(
                "SELECT password_hash, role_name FROM app_user WHERE username = ?", TestUserSeeder.USER_USERNAME));
        assertEquals(initialClearer, jdbcTemplate.queryForMap(
                "SELECT password_hash, role_name FROM app_user WHERE username = ?", TestUserSeeder.CLEARER_USERNAME));
        assertEquals(initialAdmin, jdbcTemplate.queryForMap(
                "SELECT password_hash, role_name FROM app_user WHERE username = ?", TestUserSeeder.ADMIN_USERNAME));
        assertEquals(3, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM app_user", Integer.class));
        assertTrue(passwordEncoder.matches(TestUserSeeder.USER_PASSWORD, (String) initialUser.get("PASSWORD_HASH"))
                || passwordEncoder.matches(TestUserSeeder.USER_PASSWORD, (String) initialUser.get("password_hash")));
    }

    private MockHttpSession login(String username, String password, String role) throws Exception {
        MvcResult result = mockMvc.perform(formLogin().user(username).password(password))
                .andExpect(status().is3xxRedirection())
                .andExpect(authenticated().withUsername(username).withRoles(role))
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private static org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder createOrder() {
        return createOrder("Casey Customer");
    }

    private static org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder createOrder(
            String customerName) {
        return multipart("/api/orders")
                .param("customerName", customerName)
                .param("customerContact", "casey@example.test")
                .param("address", "42 Snow Street")
                .param("notes", "Clear the front path")
                .param("boundary", VALID_BOUNDARY);
    }

    private String createOrderId(org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder request)
            throws Exception {
        MvcResult created = mockMvc.perform(request).andExpect(status().isCreated()).andReturn();
        return objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText();
    }

    private void approveClearerInDatabase() {
        jdbcTemplate.update("INSERT INTO snow_clearer_verification "
                        + "(username, applicant_name, contact, experience, status, submitted_at, reviewed_by, reviewed_at) "
                        + "VALUES (?, ?, ?, ?, 'APPROVED', CURRENT_TIMESTAMP, ?, CURRENT_TIMESTAMP)",
                TestUserSeeder.CLEARER_USERNAME, "Alex Clearer", "alex@example.test", "Test verification",
                TestUserSeeder.ADMIN_USERNAME);
    }
}
