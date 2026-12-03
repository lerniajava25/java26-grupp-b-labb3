package org.example.java26gruppblabb3;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class GeminiConfigurationTests {
    @TempDir
    Path directory;

    @Test
    void defaultsWorkWithoutEnvFileOrApiKey() throws IOException {
        try (var context = start(Map.of())) {
            Settings settings = context.getBean(Settings.class);
            assertFalse(settings.enabled());
            assertEquals("gemini-3.5-flash-lite", settings.model());
            assertEquals("", settings.key());
        }
    }

    @Test
    void loadsLocalSettingsAndEnvironmentOverridesThem() throws IOException {
        Files.writeString(directory.resolve(".env"), "GEMINI_API_KEY=local-placeholder\n"
                + "SNOWCLEAR_IMAGEANALYSIS_ENABLED=true\n"
                + "SNOWCLEAR_IMAGEANALYSIS_MODEL=local-model\n");
        try (var context = start(Map.of())) {
            assertEquals(new Settings(true, "local-model", "local-placeholder"), context.getBean(Settings.class));
        }
        try (var context = start(Map.of("GEMINI_API_KEY", "env-placeholder",
                "SNOWCLEAR_IMAGEANALYSIS_ENABLED", "false", "SNOWCLEAR_IMAGEANALYSIS_MODEL", "env-model"))) {
            assertEquals(new Settings(false, "env-model", "env-placeholder"), context.getBean(Settings.class));
        }
    }

    private ConfigurableApplicationContext start(Map<String, Object> environment) throws IOException {
        String properties = Files.readString(Path.of("src/main/resources/application.properties"))
                .replace("optional:file:.env[.properties]",
                        "optional:" + directory.resolve(".env").toUri() + "[.properties]");
        Path config = directory.resolve("application.properties");
        Files.writeString(config, properties);
        return new SpringApplicationBuilder(TestConfiguration.class)
                .web(WebApplicationType.NONE)
                .initializers(context -> context.getEnvironment().getPropertySources().replace(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, environment)))
                .run("--spring.config.location=" + config.toUri());
    }

    @Configuration(proxyBeanMethods = false)
    static class TestConfiguration {
        @Bean
        Settings settings(@Value("${snowclear.image-analysis.enabled:false}") boolean enabled,
                          @Value("${snowclear.image-analysis.model:gemini-3.5-flash-lite}") String model,
                          @Value("${GEMINI_API_KEY:}") String key) {
            return new Settings(enabled, model, key);
        }
    }

    record Settings(boolean enabled, String model, String key) { }
}