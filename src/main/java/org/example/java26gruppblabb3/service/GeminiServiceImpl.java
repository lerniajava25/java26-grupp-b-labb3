package org.example.java26gruppblabb3.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

@Service
public class GeminiServiceImpl implements GeminiService {
    private static final Logger log = LoggerFactory.getLogger(GeminiServiceImpl.class);
    private static final int MAX_REQUEST_BYTES = 20_000_000;
    private static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;
    private static final long MAX_IMAGE_PIXELS = 40_000_000L;
    private final ObjectMapper mapper;
    private final boolean enabled;
    private final String model;
    private final String apiKey;
    private final Duration requestTimeout;
    private final HttpClient client;

    @Autowired
    public GeminiServiceImpl(ObjectMapper mapper,
            @Value("${snowclear.image-analysis.enabled:false}") boolean enabled,
            @Value("${snowclear.image-analysis.model:gemini-3.5-flash-lite}") String model,
            @Value("${GEMINI_API_KEY:}") String apiKey,
            @Value("${gemini.connect-timeout:10s}") Duration connectTimeout,
            @Value("${gemini.request-timeout:60s}") Duration requestTimeout) {
        this(mapper, enabled, model, apiKey, connectTimeout, requestTimeout,
                HttpClient.newBuilder().connectTimeout(connectTimeout).build());
    }

    GeminiServiceImpl(ObjectMapper mapper, boolean enabled, String model, String apiKey,
                      Duration connectTimeout, Duration requestTimeout, HttpClient client) {
        if (connectTimeout.isNegative() || connectTimeout.isZero()
                || requestTimeout.isNegative() || requestTimeout.isZero()) {
            log.warn("Gemini configuration has a non-positive timeout.");
            throw new IllegalArgumentException("Gemini timeouts must be positive.");
        }
        this.mapper = mapper;
        this.enabled = enabled;
        this.model = model;
        this.apiKey = apiKey;
        this.requestTimeout = requestTimeout;
        this.client = client;
    }

    @Override
    public JsonNode generate(String prompt, JsonNode jsonSchema, List<Image> images) {
        if (!enabled) {
            log.warn("Gemini analysis was requested while disabled.");
            throw new GeminiException("Gemini is disabled.");
        }
        if (apiKey == null || apiKey.isBlank() || model == null || !model.matches("[A-Za-z0-9._-]+")) {
            log.warn("Gemini configuration is invalid: {}.",
                    apiKey == null || apiKey.isBlank() ? "API key missing" : "model invalid");
            throw new GeminiException("Gemini configuration is invalid.");
        }
        if (prompt == null || prompt.isBlank() || jsonSchema == null || !jsonSchema.isObject() || images == null) {
            throw new IllegalArgumentException("A prompt, JSON schema object, and image list are required.");
        }
        try {
            ObjectNode request = mapper.createObjectNode();
            ArrayNode parts = request.putArray("contents").addObject().putArray("parts");
            parts.addObject().put("text", prompt);
            for (Image image : images) {
                addImage(parts, image);
            }
            ObjectNode config = request.putObject("generationConfig");
            config.put("responseMimeType", "application/json");
            config.set("responseJsonSchema", jsonSchema);
            byte[] body = mapper.writeValueAsBytes(request);
            if (body.length > MAX_REQUEST_BYTES) {
                throw new IllegalArgumentException("Gemini request exceeds the inline size limit.");
            }
            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent"))
                    .timeout(requestTimeout)
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", apiKey)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            HttpResponse<String> response = client.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("Gemini returned HTTP status {}.", response.statusCode());
                throw new GeminiException("Gemini request failed (HTTP " + response.statusCode() + ").");
            }
            JsonNode candidate = mapper.readTree(response.body()).path("candidates").path(0);
            if (!"STOP".equals(candidate.path("finishReason").asText())) {
                String reason = candidate.path("finishReason").asText();
                log.warn("Gemini response incomplete; finish reason: {}.", safeFinishReason(reason));
                throw new GeminiException("Gemini did not complete the response.");
            }
            StringBuilder text = new StringBuilder();
            for (JsonNode part : candidate.path("content").path("parts")) {
                if (part.path("text").isTextual() && !part.path("thought").asBoolean(false)) {
                    text.append(part.path("text").asText());
                }
            }
            JsonNode result = mapper.readTree(text.toString());
            if (result == null || result.isMissingNode()) {
                log.warn("Gemini returned invalid JSON in the generated content.");
                throw new GeminiException("Gemini returned an invalid JSON response.");
            }
            return result;
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            log.warn("Gemini request was interrupted.");
            throw new GeminiException("Gemini request was interrupted.");
        } catch (HttpTimeoutException _) {
            log.warn("Gemini request timed out.");
            throw new GeminiException("Gemini request failed or timed out.");
        } catch (IOException _) {
            log.warn("Gemini request or image preparation failed due to an I/O error.");
            throw new GeminiException("Gemini request failed or timed out.");
        } catch (tools.jackson.core.JacksonException _) {
            log.warn("Gemini returned invalid JSON or JSON processing failed.");
            throw new GeminiException("Gemini returned an invalid JSON response.");
        }
    }

    private static String safeFinishReason(String reason) {
        return switch (reason) {
            case "MAX_TOKENS", "SAFETY", "RECITATION", "LANGUAGE", "OTHER", "BLOCKLIST",
                    "PROHIBITED_CONTENT", "SPII", "MALFORMED_FUNCTION_CALL", "IMAGE_SAFETY",
                    "UNEXPECTED_TOOL_CALL", "TOO_MANY_TOOL_CALLS", "NO_IMAGE", "IMAGE_OTHER",
                    "IMAGE_RECITATION", "FINISH_REASON_UNSPECIFIED" -> reason;
            case "" -> "missing";
            default -> "unrecognized";
        };
    }

    private void addImage(ArrayNode parts, Image image) throws IOException {
        if (image == null || image.bytes() == null || image.bytes().length == 0
                || image.bytes().length > MAX_IMAGE_BYTES || image.contentType() == null) {
            throw new IllegalArgumentException("Invalid Gemini image.");
        }
        String type = image.contentType().toLowerCase(Locale.ROOT);
        byte[] bytes = image.bytes();
        if (type.equals("image/gif")) {
            bytes = convertGif(bytes);
            type = "image/png";
        } else if (!type.equals("image/png") && !type.equals("image/jpeg")) {
            throw new IllegalArgumentException("Unsupported Gemini image type.");
        }
        ObjectNode data = parts.addObject().putObject("inlineData");
        data.put("mimeType", type);
        data.put("data", Base64.getEncoder().encodeToString(bytes));
    }

    private byte[] convertGif(byte[] bytes) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                throw new IllegalArgumentException("Invalid GIF image.");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("gif");
            if (!readers.hasNext()) {
                throw new IllegalArgumentException("GIF conversion is unavailable.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > 12_000 || height > 12_000
                        || (long) width * height > MAX_IMAGE_PIXELS) {
                    throw new IllegalArgumentException("GIF dimensions exceed the limit.");
                }
                BufferedImage frame = reader.read(0);
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                if (frame == null || !ImageIO.write(frame, "png", output)) {
                    throw new IllegalArgumentException("Invalid GIF image.");
                }
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        }
    }
}