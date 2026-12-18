package com.alcovia.tools.data;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "alcovia")
public record AlcoviaProperties(
    String dataDir,
    String actionsLogPath,
    CorsProperties cors,
    AiProperties ai
) {
    public record CorsProperties(List<String> allowedOrigins) {}

    public record AiProperties(String apiKey, String model, int maxMessages) {
        public boolean isConfigured() {
            return apiKey != null && !apiKey.isBlank() && !"not-configured".equals(apiKey.trim());
        }
    }
}
