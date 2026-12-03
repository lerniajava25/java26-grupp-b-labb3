package org.example.java26gruppblabb3.service;

import tools.jackson.databind.JsonNode;

import java.util.List;

public interface GeminiService {
    JsonNode generate(String prompt, JsonNode jsonSchema, List<Image> images);

    record Image(String contentType, byte[] bytes) {
    }

    class GeminiException extends RuntimeException {
        public GeminiException(String message) {
            super(message);
        }
    }
}