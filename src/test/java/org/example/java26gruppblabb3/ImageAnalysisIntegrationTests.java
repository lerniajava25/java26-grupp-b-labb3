package org.example.java26gruppblabb3;

import org.example.java26gruppblabb3.service.ImageAnalysisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:imageanalysis;DB_CLOSE_DELAY=-1",
        "spring.docker.compose.enabled=false",
        "snowclear.image-analysis.enabled=true"
})
@AutoConfigureMockMvc
@Import(ImageAnalysisIntegrationTests.TestConfigurationBeans.class)
class ImageAnalysisIntegrationTests {
    private static final String BOUNDARY = "[{\"lat\":59.32,\"lng\":18.06},{\"lat\":59.32,\"lng\":18.07},"
            + "{\"lat\":59.33,\"lng\":18.07},{\"lat\":59.33,\"lng\":18.06},"
            + "{\"lat\":59.32,\"lng\":18.06}]";

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired FakeAnalysis analysis;
    @Autowired RecordingStorage storage;

    @BeforeEach
    void reset() {
        jdbcTemplate.update("DELETE FROM snow_order_photo");
        jdbcTemplate.update("DELETE FROM snow_order");
        storage.clear();
        analysis.reset();
    }

    @Test
    void exposesOnlyTheEnabledFlag() throws Exception {
        mockMvc.perform(get("/api/orders/config"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/orders/config")
                        .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imageAnalysisEnabled").value(true))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void acceptsSnowAndPassesValidatedImageToAnalysis() throws Exception {
        byte[] bytes = png();
        analysis.results.add(ImageAnalysisService.Result.SNOW_PRESENT);
        mockMvc.perform(order().file(image(bytes, "image/png")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.photos.length()").value(1));
        assertEquals(1, analysis.calls.size());
        assertEquals("image/png", analysis.calls.get(0).contentType());
        assertArrayEquals(bytes, analysis.calls.get(0).bytes());
        assertEquals(1, storage.size());
        assertEquals(1, count("snow_order"));
        assertEquals(1, count("snow_order_photo"));
    }

    @Test
    void rejectsSnowAbsentWithoutWrites() throws Exception {
        analysis.results.add(ImageAnalysisService.Result.SNOW_ABSENT);
        assertRejected(order().file(image(png(), "image/png")));
        assertEquals(1, analysis.calls.size());
    }

    @Test
    void rejectsUncertainWithoutWrites() throws Exception {
        analysis.results.add(ImageAnalysisService.Result.UNCERTAIN);
        assertRejected(order().file(image(png(), "image/png")));
        assertEquals(1, analysis.calls.size());
    }

    @Test
    void rejectsMixedBatchWithoutWrites() throws Exception {
        analysis.results.add(ImageAnalysisService.Result.SNOW_PRESENT);
        analysis.results.add(ImageAnalysisService.Result.SNOW_ABSENT);
        byte[] bytes = png();
        assertRejected(order().file(image(bytes, "image/png")).file(image(bytes, "image/png")));
        assertEquals(2, analysis.calls.size());
    }

    @Test
    void validatesEntireBatchBeforeAnalysis() throws Exception {
        byte[] bytes = png();
        assertRejected(order().file(image(bytes, "image/png"))
                .file(image(new byte[] {1, 2, 3}, "image/png")));
        assertRejected(order().file(image(bytes, "image/jpeg")));
        assertEquals(0, analysis.calls.size());
    }

    @Test
    void permitsOrderWithoutImagesWithoutCallingAnalysis() throws Exception {
        mockMvc.perform(order()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.photos.length()").value(0));
        assertEquals(0, analysis.calls.size());
        assertEquals(1, count("snow_order"));
        assertEquals(0, count("snow_order_photo"));
        assertEquals(0, storage.size());
    }

    private void assertRejected(MockMultipartHttpServletRequestBuilder request) throws Exception {
        mockMvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").exists());
        assertEquals(0, storage.putCount);
        assertEquals(0, storage.size());
        assertEquals(0, count("snow_order"));
        assertEquals(0, count("snow_order_photo"));
    }

    private int count(String table) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    static MockMultipartHttpServletRequestBuilder order() {
        return multipart("/api/orders")
                .with(SecurityMockMvcRequestPostProcessors.user("snowuser").roles("USER"))
                .with(SecurityMockMvcRequestPostProcessors.csrf())
                .param("customerName", "Casey Customer")
                .param("customerContact", "casey@example.test").param("address", "42 Snow Street")
                .param("boundary", BOUNDARY);
    }

    static MockMultipartFile image(byte[] bytes, String type) {
        return new MockMultipartFile("photos", "area.png", type, bytes);
    }

    static byte[] png() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", output));
        return output.toByteArray();
    }

    @TestConfiguration
    static class TestConfigurationBeans {
        @Bean @Primary
        FakeAnalysis fakeAnalysis() {
            return new FakeAnalysis();
        }

        @Bean @Primary
        RecordingStorage fakePhotoStorage() {
            return new RecordingStorage();
        }
    }

    static class RecordingStorage extends SnowOrderIntegrationTests.FakePhotoStorage {
        int putCount;

        @Override
        public void put(String key, String contentType, byte[] bytes) {
            putCount++;
            super.put(key, contentType, bytes);
        }

        @Override
        void clear() {
            super.clear();
            putCount = 0;
        }
    }

    static class FakeAnalysis implements ImageAnalysisService {
        record Call(String contentType, byte[] bytes) { }
        final Queue<Result> results = new ArrayDeque<>();
        final List<Call> calls = new ArrayList<>();

        @Override
        public Result analyze(String contentType, byte[] bytes) {
            calls.add(new Call(contentType, bytes.clone()));
            return results.remove();
        }

        void reset() {
            results.clear();
            calls.clear();
        }
    }
}

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:imageanalysisdisabled;DB_CLOSE_DELAY=-1",
        "spring.docker.compose.enabled=false",
        "snowclear.image-analysis.enabled=false"
})
@AutoConfigureMockMvc
@Import(ImageAnalysisIntegrationTests.TestConfigurationBeans.class)
class ImageAnalysisDisabledIntegrationTests {
    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired ImageAnalysisIntegrationTests.FakeAnalysis analysis;
    @Autowired ImageAnalysisIntegrationTests.RecordingStorage storage;

    @BeforeEach
    void reset() {
        jdbcTemplate.update("DELETE FROM snow_order_photo");
        jdbcTemplate.update("DELETE FROM snow_order");
        storage.clear();
        analysis.reset();
    }

    @Test
    void acceptsImageWithoutCallingAnalysisWhenDisabled() throws Exception {
        mockMvc.perform(ImageAnalysisIntegrationTests.order().file(
                        ImageAnalysisIntegrationTests.image(ImageAnalysisIntegrationTests.png(), "image/png")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.photos.length()").value(1));
        assertEquals(0, analysis.calls.size());
        assertEquals(1, storage.size());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM snow_order", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM snow_order_photo", Integer.class));
    }
}