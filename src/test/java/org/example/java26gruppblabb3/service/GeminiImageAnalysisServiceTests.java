package org.example.java26gruppblabb3.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class GeminiImageAnalysisServiceTests {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void acceptsOnlyExactStructuredClassifications() {
        for (ImageAnalysisService.Result expected : ImageAnalysisService.Result.values()) {
            var service = serviceReturning("{\"result\":\"" + expected + "\"}");
            assertEquals(expected, service.analyze("image/png", new byte[]{1}));
        }
        for (String invalid : new String[]{"{}", "null", "[]", "{\"result\":1}",
                "{\"result\":\"OTHER\"}", "{\"result\":\"SNOW_PRESENT\",\"extra\":true}"}) {
            assertThrows(GeminiService.GeminiException.class,
                    () -> serviceReturning(invalid).analyze("image/png", new byte[]{1}));
        }
    }

    @Test
    void logsInvalidClassificationWithoutResponseContent() {
        Logger logger = (Logger) LoggerFactory.getLogger(GeminiImageAnalysisService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThrows(GeminiService.GeminiException.class,
                    () -> serviceReturning("{\"result\":\"sensitive-value\"}").analyze("image/png", new byte[]{1}));
            assertThrows(GeminiService.GeminiException.class,
                    () -> serviceReturning("{}").analyze("image/png", new byte[]{1}));
            String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                    .collect(java.util.stream.Collectors.joining("\n"));
            assertTrue(logs.contains("unrecognized classification"));
            assertTrue(logs.contains("invalid classification response structure"));
            assertFalse(logs.contains("sensitive-value"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    private GeminiImageAnalysisService serviceReturning(String json) {
        return new GeminiImageAnalysisService((prompt, schema, images) -> mapper.readTree(json), mapper);
    }
}