package com.eventripple.producer.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;

import java.util.Map;

/**
 * Prevents the backend aggregator's {@code SERVER_PORT} environment variable from overriding
 * a sample app's own port via Spring Boot relaxed binding when {@code .env} is sourced.
 *
 * <p>Inserts the app-specific {@code server.port} and {@code server.address} immediately
 * before {@code systemEnvironment}, so CLI args ({@code --server.port}) and JVM system
 * properties ({@code -Dserver.port}) still take precedence.
 */
public final class ProducerApplicationRunner {

    private static final String PROPERTY_SOURCE_NAME = "producerAppServerOverrides";

    private ProducerApplicationRunner() {
    }

    public static void run(Class<?> applicationClass, String envPrefix, int defaultPort, String[] args) {
        SpringApplication app = new SpringApplication(applicationClass);
        app.addListeners((ApplicationEnvironmentPreparedEvent event) ->
                configureEnvironment(event.getEnvironment(), envPrefix, defaultPort));
        app.run(args);
    }

    public static void configureEnvironment(
            ConfigurableEnvironment env,
            String envPrefix,
            int defaultPort
    ) {
        String portKey = envPrefix + "_SERVER_PORT";
        String addressKey = envPrefix + "_SERVER_ADDRESS";
        String resolvedPort = env.getProperty(portKey, String.valueOf(defaultPort));
        String resolvedAddress = env.getProperty(addressKey, "127.0.0.1");

        MapPropertySource overrideSource = new MapPropertySource(
                PROPERTY_SOURCE_NAME,
                Map.of(
                        "server.port", resolvedPort,
                        "server.address", resolvedAddress
                )
        );
        MutablePropertySources sources = env.getPropertySources();
        sources.remove(PROPERTY_SOURCE_NAME);
        if (sources.contains(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)) {
            sources.addBefore(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, overrideSource);
        } else {
            sources.addFirst(overrideSource);
        }
    }
}
