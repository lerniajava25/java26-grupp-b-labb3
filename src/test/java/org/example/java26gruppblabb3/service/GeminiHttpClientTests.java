package org.example.java26gruppblabb3.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class GeminiHttpClientTests {
    private static final String KEY = "secret-test-api-key";
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient client = mock(HttpClient.class);
    private GeminiService service;

    @BeforeEach
    void setUp() {
        service = service(true, KEY);
    }

    private GeminiService service(boolean enabled, String key) {
        return new GeminiServiceImpl(mapper, enabled, "gemini-test", key,
                Duration.ofSeconds(1), Duration.ofSeconds(2), client);
    }

    @SuppressWarnings("unchecked")
    private void respond(int status, String body) throws Exception {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
    }

    private JsonNode generate(List<GeminiService.Image> images) {
        return service.generate("Is there snow?", mapper.readTree("{\"type\":\"object\"}"), images);
    }

    @Test
    void sendsStructuredRequestAndReturnsResult() throws Exception {
        respond(200, "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"{\\\"snow\\\":true}\"}]}}]}");
        assertTrue(generate(List.of()).path("snow").asBoolean());
        HttpRequest request = request();
        assertEquals(KEY, request.headers().firstValue("x-goog-api-key").orElseThrow());
        assertFalse(request.uri().toString().contains(KEY));
        JsonNode body = body(request);
        assertEquals("application/json", body.path("generationConfig").path("responseMimeType").asText());
        assertEquals("object", body.path("generationConfig").path("responseJsonSchema").path("type").asText());
        assertFalse(body.toString().contains(KEY));
    }

    @Test
    void rejectsMalformedAndUnexpectedResponses() throws Exception {
        for (String body : List.of("not json", "{}", "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"not json\"}]}}]}")) {
            respond(200, body);
            assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
        }
    }

    @Test
    void hidesProviderErrorBodyAndKeyForRateLimit() throws Exception {
        respond(429, "provider error " + KEY);
        GeminiService.GeminiException error = assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
        assertTrue(error.getMessage().contains("429"));
        assertFalse(error.toString().contains(KEY));
        assertNull(error.getCause());
    }

    @Test
    void hidesNetworkFailureDetails() throws Exception {
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("network failure " + KEY));
        GeminiService.GeminiException error = assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
        assertFalse(error.toString().contains(KEY));
        assertNull(error.getCause());
    }

    @Test
    void missingKeyAndDisabledModeNeverCallHttp() {
        service = service(true, " ");
        assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
        service = service(false, KEY);
        assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
        verifyNoInteractions(client);
    }

    @Test
    void logsSafeDiagnosticsForProviderFailures() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(GeminiServiceImpl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            service = service(true, " ");
            assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
            service = service(true, KEY);
            respond(429, KEY);
            assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
            respond(200, "{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\"}]}");
            assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
            respond(200, "{\"candidates\":[{\"finishReason\":\"" + KEY + "\"}]}");
            assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
            respond(200, "not json " + KEY);
            assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
            when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                    .thenThrow(new HttpTimeoutException(KEY));
            assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
            doThrow(new IOException(KEY)).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
            assertThrows(GeminiService.GeminiException.class, () -> generate(List.of()));
            String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                    .collect(java.util.stream.Collectors.joining("\n"));
            assertTrue(logs.contains("API key missing"));
            assertTrue(logs.contains("429"));
            assertTrue(logs.contains("MAX_TOKENS"));
            assertTrue(logs.contains("unrecognized"));
            assertTrue(logs.contains("invalid JSON"));
            assertTrue(logs.contains("timed out"));
            assertTrue(logs.contains("I/O error"));
            assertFalse(logs.contains(KEY));
            assertTrue(appender.list.stream().allMatch(event -> event.getThrowableProxy() == null));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void convertsGifToPngBeforeSending() throws Exception {
        ByteArrayOutputStream gif = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), "gif", gif));
        respond(200, "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"{}\"}]}}]}");
        generate(List.of(new GeminiService.Image("image/gif", gif.toByteArray())));
        JsonNode image = body(request()).path("contents").path(0).path("parts").path(1).path("inlineData");
        assertEquals("image/png", image.path("mimeType").asText());
        byte[] bytes = Base64.getDecoder().decode(image.path("data").asText());
        assertArrayEquals(new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47}, java.util.Arrays.copyOf(bytes, 4));
        assertEquals(3, ImageIO.read(new ByteArrayInputStream(bytes)).getHeight());
    }

    @SuppressWarnings("unchecked")
    private HttpRequest request() throws Exception {
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).send(captor.capture(), any(HttpResponse.BodyHandler.class));
        return captor.getValue();
    }

    private JsonNode body(HttpRequest request) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer buffer) {
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                output.writeBytes(bytes);
            }
            public void onError(Throwable error) { throw new AssertionError(error); }
            public void onComplete() { }
        });
        return mapper.readTree(output.toString(StandardCharsets.UTF_8));
    }
}