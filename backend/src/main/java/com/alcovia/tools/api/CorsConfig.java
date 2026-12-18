package com.alcovia.tools.api;

import com.alcovia.tools.data.AlcoviaProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class CorsConfig implements WebMvcConfigurer {

    private final AlcoviaProperties properties;

    public CorsConfig(AlcoviaProperties properties) {
        this.properties = properties;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] origins = properties.cors() != null && properties.cors().allowedOrigins() != null
            ? properties.cors().allowedOrigins().toArray(String[]::new)
            : new String[]{"http://localhost:3000"};
        registry.addMapping("/**")
            .allowedOrigins(origins)
            .allowedMethods("GET", "POST", "OPTIONS")
            .allowedHeaders("*");
    }
}
