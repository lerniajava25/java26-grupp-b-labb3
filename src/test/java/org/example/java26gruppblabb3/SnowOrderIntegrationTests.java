package org.example.java26gruppblabb3;

import org.example.java26gruppblabb3.exception.ApiExceptionHandler;
import org.example.java26gruppblabb3.storage.PhotoStorage;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:snowclearing;DB_CLOSE_DELAY=-1",
        "snowclear.image-analysis.enabled=false"})
@AutoConfigureMockMvc
@Import(SnowOrderIntegrationTests.TestStorageConfiguration.class)
class SnowOrderIntegrationTests {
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
    private FakePhotoStorage photoStorage;

    @BeforeEach
    void clearDatabase() {
        jdbcTemplate.update("DELETE FROM snow_clearer_verification");
        jdbcTemplate.update("DELETE FROM snow_order_photo");
        jdbcTemplate.update("DELETE FROM snow_order");
        jdbcTemplate.update("INSERT INTO snow_clearer_verification "
                        + "(username, applicant_name, contact, experience, status, submitted_at, reviewed_by, reviewed_at) "
                        + "VALUES ('snowclearer', 'Alex Clearer', 'alex@example.test', 'Test verification', "
                        + "'APPROVED', CURRENT_TIMESTAMP, 'snowadmin', CURRENT_TIMESTAMP)");
        photoStorage.clear();
    }

    @Test
    void createsOrderAndRetrievesPhotoThroughStorage() throws Exception {
        byte[] imageBytes = createPng();
        MvcResult result = mockMvc.perform(validOrder(image("area.png", "image/png", imageBytes)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.canManage").value(true))
                .andExpect(jsonPath("$.boundary.length()").value(5))
                .andExpect(jsonPath("$.photos.length()").value(1))
                .andReturn();

        JsonNode order = objectMapper.readTree(result.getResponse().getContentAsString());
        String orderId = order.get("id").asText();
        String photoId = order.get("photos").get(0).get("id").asText();

        mockMvc.perform(get("/api/orders")
                        .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].address").value("42 Snow Street"))
                .andExpect(jsonPath("$[0].photoCount").value(1));
        mockMvc.perform(get("/api/orders/{orderId}/photos/{photoId}", orderId, photoId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER")))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andExpect(content().bytes(imageBytes));
        assertEquals(1, photoStorage.size());
    }

    @Test
    void onlyCreatorCanEditOrDeleteAnOpenOrder() throws Exception {
        MvcResult created = mockMvc.perform(validOrder(image("area.png", "image/png", createPng())))
                .andExpect(status().isCreated())
                .andReturn();
        String orderId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText();
        mockMvc.perform(get("/api/orders/{orderId}", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canManage").value(false));
        byte[] changes = objectMapper.writeValueAsBytes(Map.of(
                "customerName", "Updated Customer",
                "customerContact", "updated@example.test",
                "address", "99 Winter Road",
                "notes", "Clear the back path",
                "boundary", objectMapper.readTree(VALID_BOUNDARY.replace("59.32", "59.321"))));

        mockMvc.perform(put("/api/orders/{orderId}", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changes))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/orders/{orderId}", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("someone-else").roles("USER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isNotFound());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM snow_order", Integer.class));

        mockMvc.perform(put("/api/orders/{orderId}", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changes))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerName").value("Updated Customer"))
                .andExpect(jsonPath("$.address").value("99 Winter Road"))
                .andExpect(jsonPath("$.boundary[0].lat").value(59.321))
                .andExpect(jsonPath("$.canManage").value(true));

        mockMvc.perform(delete("/api/orders/{orderId}", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isNoContent());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM snow_order", Integer.class));
        assertEquals(0, photoStorage.size());
    }

    @Test
    void claimedOrdersCannotBeEditedOrDeleted() throws Exception {
        String orderId = createOrderAndGetId();
        mockMvc.perform(post("/api/orders/{orderId}/claim", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "clearerName", "Alex", "clearerContact", "alex@example.test"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canManage").value(false));

        byte[] changes = objectMapper.writeValueAsBytes(Map.of(
                "customerName", "Updated Customer",
                "customerContact", "updated@example.test",
                "address", "99 Winter Road",
                "notes", "Clear the back path",
                "boundary", objectMapper.readTree(VALID_BOUNDARY)));
        mockMvc.perform(put("/api/orders/{orderId}", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changes))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/orders/{orderId}", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void acceptsSupportedFormatsAndRetrievesTheirOriginalBytes() throws Exception {
        for (String format : List.of("jpeg", "png", "gif")) {
            byte[] bytes = createImage(format);
            String type = "image/" + format;
            MvcResult result = mockMvc.perform(validOrder(image("area." + format, type, bytes)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.photos.length()").value(1))
                    .andReturn();
            JsonNode order = objectMapper.readTree(result.getResponse().getContentAsString());
            mockMvc.perform(get("/api/orders/{orderId}/photos/{photoId}",
                            order.get("id").asText(), order.get("photos").get(0).get("id").asText())
                            .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER")))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(type))
                    .andExpect(content().bytes(bytes));
        }
        assertEquals(3, photoStorage.size());
    }

    @Test
    void rejectsInvalidPhotosAndMixedBatchesBeforeAnyWrites() throws Exception {
        byte[] png = createPng();
        List<MockMultipartFile> invalid = List.of(
                image("empty.png", "image/png", new byte[0]),
                image("corrupt.png", "image/png", Arrays.copyOf(png, 20)),
                image("wrong.png", "image/jpeg", png),
                image("text.png", "image/png", new byte[] {1, 2, 3}));
        for (MockMultipartFile bad : invalid) {
            assertRejectedWithoutWrites(validOrder(bad));
            assertRejectedWithoutWrites(validOrder(image("valid.png", "image/png", png)).file(bad));
        }
    }

    @Test
    void enforcesPhotoSizeAndCountBoundaries() throws Exception {
        byte[] atLimit = Arrays.copyOf(createPng(), 10 * 1024 * 1024);
        mockMvc.perform(validOrder(image("limit.png", "image/png", atLimit)))
                .andExpect(status().isCreated());
        clearDatabase();
        assertRejectedWithoutWrites(validOrder(image("large.png", "image/png", Arrays.copyOf(atLimit, atLimit.length + 1))));

        byte[] png = createPng();
        var five = validOrder(null);
        var six = validOrder(null);
        for (int i = 0; i < 6; i++) {
            MockMultipartFile file = image("area" + i + ".png", "image/png", png);
            if (i < 5) five.file(file);
            six.file(file);
        }
        mockMvc.perform(five).andExpect(status().isCreated()).andExpect(jsonPath("$.photos.length()").value(5));
        clearDatabase();
        assertRejectedWithoutWrites(six);
    }

    @Test
    void uploadSizeExceptionReportsBothMultipartLimits() {
        var response = new ApiExceptionHandler(org.springframework.util.unit.DataSize.ofMegabytes(10),
                org.springframework.util.unit.DataSize.ofMegabytes(55)).handleUploadTooLarge(new MaxUploadSizeExceededException(1));
        assertEquals(413, response.getStatusCode().value());
        assertEquals("Upload too large. Each image must be no larger than 10 MiB and the entire request no larger than 55 MiB.",
                response.getBody().error());
    }

    private void assertRejectedWithoutWrites(org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder request)
            throws Exception {
        mockMvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").exists());
        assertEquals(0, photoStorage.putCount);
        assertEquals(0, photoStorage.size());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM snow_order", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM snow_order_photo", Integer.class));
    }

    @Test
    void validatesCustomerAndClearerNames() throws Exception {
        for (String invalid : List.of("", "   ", "---", "123", "Anna2", "Anna@", "A\nB", "A".repeat(101))) {
            mockMvc.perform(multipart("/api/orders")
                            .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER"))
                            .with(SecurityMockMvcRequestPostProcessors.csrf())
                            .param("customerName", invalid)
                            .param("customerContact", "casey@example.test")
                            .param("address", "42 Snow Street")
                            .param("boundary", VALID_BOUNDARY))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").exists());
        }
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM snow_order", Integer.class));

        MvcResult result = mockMvc.perform(multipart("/api/orders")
                        .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf())
                        .param("customerName", "  Åsa O’Neill-Sjöberg  ")
                        .param("customerContact", "casey@example.test")
                        .param("address", "42 Snow Street")
                        .param("boundary", VALID_BOUNDARY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerName").value("Åsa O’Neill-Sjöberg"))
                .andReturn();
        String orderId = objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
        for (String invalid : List.of("", " \u00a0 ", "'--", "李1", "Sam!", "A".repeat(101))) {
            mockMvc.perform(post("/api/orders/{orderId}/claim", orderId)
                            .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER"))
                            .with(SecurityMockMvcRequestPostProcessors.csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(Map.of("clearerName", invalid, "clearerContact", "alex@example.test"))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").exists());
        }
        mockMvc.perform(post("/api/orders/{orderId}/claim", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of("clearerContact", "alex@example.test"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/orders/{orderId}/claim", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of("clearerName", "  李 O'Neil E\u0301  ", "clearerContact", "alex@example.test"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clearerName").value("李 O'Neil E\u0301"));
    }

    @Test
    void validatesContactInformationWithoutChangingDatabaseOnFailure() throws Exception {
        List<String> invalidContacts = List.of("", " \u00a0 ", "hello", "a@b", "a..b@example.com",
                "a@-example.com", "a@example..com", "a@example.com!", "123456", "1234567890123456",
                "123+456789", "(123456789", "123)456789", "123/456789", "x".repeat(201));
        for (String invalid : invalidContacts) {
            mockMvc.perform(multipart("/api/orders")
                            .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER"))
                            .with(SecurityMockMvcRequestPostProcessors.csrf())
                            .param("customerName", "Casey Customer")
                            .param("customerContact", invalid)
                            .param("address", "42 Snow Street")
                            .param("boundary", VALID_BOUNDARY))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(multipart("/api/orders")
                        .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf())
                        .param("customerName", "Casey Customer")
                        .param("address", "42 Snow Street").param("boundary", VALID_BOUNDARY))
                .andExpect(status().isBadRequest());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM snow_order", Integer.class));

        String orderId = createOrderAndGetId();
        for (String invalid : invalidContacts) {
            mockMvc.perform(post("/api/orders/{orderId}/claim", orderId)
                            .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER"))
                            .with(SecurityMockMvcRequestPostProcessors.csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(Map.of("clearerName", "Alex", "clearerContact", invalid))))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(post("/api/orders/{orderId}/claim", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of("clearerName", "Alex"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/orders/{orderId}", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER")))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.clearerContact").doesNotExist());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM snow_order", Integer.class));
    }

    @Test
    void acceptsAndTrimsEmailsAndInternationalPhoneNumbersForBothRoles() throws Exception {
        List<String> validContacts = List.of("  first.last+tag@example.co.uk  ", "070-123 45 67",
                "+46 (0)70 123 45 67", "+1 (212) 555-0123", "0046 70 123 45 67", "1234567");
        for (int i = 0; i < validContacts.size(); i++) {
            String contact = validContacts.get(i);
            MvcResult result = mockMvc.perform(multipart("/api/orders")
                            .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER"))
                            .with(SecurityMockMvcRequestPostProcessors.csrf())
                            .param("customerName", "Casey Customer")
                            .param("customerContact", contact)
                            .param("address", i + " Snow Street")
                            .param("boundary", VALID_BOUNDARY))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.customerContact").value(contact.trim()))
                    .andReturn();
            String orderId = objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
            mockMvc.perform(post("/api/orders/{orderId}/claim", orderId)
                            .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER"))
                            .with(SecurityMockMvcRequestPostProcessors.csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsBytes(Map.of("clearerName", "Alex", "clearerContact", contact))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.clearerContact").value(contact.trim()));
        }
    }

    @Test
    void rejectsOpenPolygonsAndNonImageUploads() throws Exception {
        mockMvc.perform(validOrder(null, "[{\"lat\":59.32,\"lng\":18.06},{\"lat\":59.32,\"lng\":18.07},"
                        + "{\"lat\":59.33,\"lng\":18.07},{\"lat\":59.33,\"lng\":18.06}]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());

        mockMvc.perform(validOrder(image("notes.txt", "text/plain", "not an image".getBytes())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Photos must be valid JPEG, PNG, or GIF images."));
        mockMvc.perform(get("/api/orders")
                        .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER")))
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void onlyOneConcurrentClearerCanClaimAnOrder() throws Exception {
        String orderId = createOrderAndGetId();
        byte[] firstClaim = objectMapper.writeValueAsBytes(Map.of(
                "clearerName", "Alex", "clearerContact", "alex@example.test"));
        byte[] secondClaim = objectMapper.writeValueAsBytes(Map.of(
                "clearerName", "Sam", "clearerContact", "sam@example.test"));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CompletableFuture<Integer> first = CompletableFuture.supplyAsync(
                    () -> claimStatus(orderId, firstClaim), executor);
            CompletableFuture<Integer> second = CompletableFuture.supplyAsync(
                    () -> claimStatus(orderId, secondClaim), executor);
            List<Integer> statuses = new ArrayList<>(List.of(
                    first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)));
            assertTrue(statuses.contains(200));
            assertTrue(statuses.contains(409));
            mockMvc.perform(get("/api/orders/{orderId}", orderId)
                            .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CLAIMED"));
            mockMvc.perform(get("/api/orders")
                            .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER")))
                    .andExpect(jsonPath("$").isEmpty());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void unverifiedClearerCannotClaimAnOpenOrder() throws Exception {
        String orderId = createOrderAndGetId();
        jdbcTemplate.update("DELETE FROM snow_clearer_verification WHERE username = 'snowclearer'");

        mockMvc.perform(post("/api/orders/{orderId}/claim", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER"))
                        .with(SecurityMockMvcRequestPostProcessors.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of(
                                "clearerName", "Alex", "clearerContact", "alex@example.test"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/orders/{orderId}", orderId)
                        .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"));
    }

    private String createOrderAndGetId() throws Exception {
        MvcResult result = mockMvc.perform(validOrder(null))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }

    private int claimStatus(String orderId, byte[] requestBody) {
        try {
            return mockMvc.perform(post("/api/orders/{orderId}/claim", orderId)
                            .with(SecurityMockMvcRequestPostProcessors.user("snowclearer").roles("CLEARER"))
                            .with(SecurityMockMvcRequestPostProcessors.csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(requestBody))
                    .andReturn().getResponse().getStatus();
        } catch (Exception exception) {
            throw new CompletionException(exception);
        }
    }

    private static org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder validOrder(
            MockMultipartFile photo
    ) {
        return validOrder(photo, VALID_BOUNDARY);
    }

    private static org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder validOrder(
            MockMultipartFile photo,
            String boundary
    ) {
        return validOrder(photo, boundary, "snowuser");
    }

    private static org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder validOrder(
            MockMultipartFile photo,
            String boundary,
            String username
    ) {
        var request = multipart("/api/orders")
                .with(SecurityMockMvcRequestPostProcessors.user(username).roles("USER"))
                .with(SecurityMockMvcRequestPostProcessors.csrf())
                .param("customerName", "Casey Customer")
                .param("customerContact", "casey@example.test")
                .param("address", "42 Snow Street")
                .param("notes", "Clear the front path")
                .param("boundary", boundary);
        if (photo != null) request.file(photo);
        return request;
    }

    private static MockMultipartFile image(String fileName, String contentType, byte[] bytes) {
        return new MockMultipartFile("photos", fileName, contentType, bytes);
    }

    private static byte[] createPng() throws Exception {
        return createImage("png");
    }

    private static byte[] createImage(String format) throws Exception {
        BufferedImage image = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        image.setRGB(1, 1, 0x336699);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, format, output));
        return output.toByteArray();
    }

    @TestConfiguration
    static class TestStorageConfiguration {
        @Bean
        @Primary
        FakePhotoStorage fakePhotoStorage() {
            return new FakePhotoStorage();
        }
    }

    static class FakePhotoStorage implements PhotoStorage {
        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
        private int putCount;

        @Override
        public void put(String key, String contentType, byte[] bytes) {
            putCount++;
            objects.put(key, bytes.clone());
        }

        @Override
        public byte[] get(String key) {
            byte[] bytes = objects.get(key);
            if (bytes == null) throw new IllegalStateException("No test object for key");
            return bytes.clone();
        }

        @Override
        public void delete(String key) {
            objects.remove(key);
        }

        int size() {
            return objects.size();
        }

        void clear() {
            objects.clear();
            putCount = 0;
        }
    }
}
