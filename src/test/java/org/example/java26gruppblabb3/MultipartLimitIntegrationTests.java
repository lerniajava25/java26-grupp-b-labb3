package org.example.java26gruppblabb3;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:multipartlimits;DB_CLOSE_DELAY=-1",
        "spring.servlet.multipart.max-file-size=1KB",
        "spring.servlet.multipart.max-request-size=4KB",
        "spring.docker.compose.enabled=false",
        "snowclear.image-analysis.enabled=false"
})
@Import(SnowOrderIntegrationTests.TestStorageConfiguration.class)
class MultipartLimitIntegrationTests {
    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SnowOrderIntegrationTests.FakePhotoStorage storage;

    @Test
    void servletRejectsBothOversizedFileAndOversizedRequest() throws Exception {
        CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        URI baseUri = URI.create("http://localhost:" + port);
        ObjectMapper objectMapper = new ObjectMapper();
        HttpResponse<String> initialSession = client.send(HttpRequest.newBuilder(baseUri.resolve("/api/session")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        JsonNode initialSessionDetails = objectMapper.readTree(initialSession.body());
        String csrfHeaderName = initialSessionDetails.get("csrfHeaderName").asText();
        String csrfToken = initialSessionDetails.get("csrfToken").asText();
        HttpRequest login = HttpRequest.newBuilder(baseUri.resolve("/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header(csrfHeaderName, csrfToken)
                .POST(HttpRequest.BodyPublishers.ofString("username=snowuser&password=snowuser-demo"))
                .build();
        HttpResponse<String> loginResponse = client.send(login, HttpResponse.BodyHandlers.ofString());
        assertEquals(302, loginResponse.statusCode());
        HttpResponse<String> authenticatedSession = client.send(
                HttpRequest.newBuilder(baseUri.resolve("/api/session")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        JsonNode authenticatedSessionDetails = objectMapper.readTree(authenticatedSession.body());
        assertEquals(true, authenticatedSessionDetails.get("authenticated").asBoolean());
        csrfHeaderName = authenticatedSessionDetails.get("csrfHeaderName").asText();
        csrfToken = authenticatedSessionDetails.get("csrfToken").asText();

        assertTooLarge(client, baseUri, csrfHeaderName, csrfToken, 1, 1025);
        assertTooLarge(client, baseUri, csrfHeaderName, csrfToken, 6, 800);
    }

    private void assertTooLarge(HttpClient client, URI baseUri, String csrfHeaderName, String csrfToken,
                                int count, int size) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (int i = 0; i < count; i++) {
            body.write(("--boundary\r\nContent-Disposition: form-data; name=\"photos\"; filename=\"a.png\"\r\n"
                    + "Content-Type: image/png\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            body.write(new byte[size]);
            body.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        }
        body.write("--boundary--\r\n".getBytes(StandardCharsets.US_ASCII));
        HttpRequest request = HttpRequest.newBuilder(baseUri.resolve("/api/orders"))
                .header("Content-Type", "multipart/form-data; boundary=boundary")
                .header(csrfHeaderName, csrfToken)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(413, response.statusCode());
        assertTrue(response.body().contains("1 KiB"));
        assertTrue(response.body().contains("4 KiB"));
        assertEquals(0, storage.size());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM snow_order", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM snow_order_photo", Integer.class));
    }
}