package com.eventripple.support;

import com.eventripple.producer.config.ProducerApplicationRunner;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SupportApplicationConfigTest {

    @Test
    void ignoresBackendEnvVarsFromDotEnvEvenUnderSystemEnvironmentPrecedence() throws Exception {
        StandardEnvironment env = new StandardEnvironment();
        MutablePropertySources sources = env.getPropertySources();
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> loaded = loader.load("application.yml", new ClassPathResource("application.yml"));
        loaded.forEach(sources::addLast);
        sources.replace(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        Map.of(
                                "SERVER_PORT", "8081",
                                "DB_HOST", "127.0.0.1",
                                "DB_PORT", "3308",
                                "DB_NAME", "eventripple",
                                "DB_USER", "eventripple",
                                "DB_PASSWORD", "backend-secret",
                                "SUPPORT_DB_PASSWORD", "support-secret",
                                "SUPPORT_SERVICE_TOKEN", "support-token"
                        )
                )
        );
        ProducerApplicationRunner.configureEnvironment(env, "SUPPORT", 8093);

        assertThat(env.getProperty("spring.application.name")).isEqualTo("support-app");
        assertThat(env.getProperty("server.port")).isEqualTo("8093");
        assertThat(env.getProperty("server.address")).isEqualTo("127.0.0.1");
        assertThat(env.getProperty("spring.datasource.url")).contains("/sample_support?").contains("127.0.0.1:3308");
        assertThat(env.getProperty("spring.datasource.username")).isEqualTo("support_app");
        assertThat(env.getProperty("spring.datasource.password")).isEqualTo("support-secret");
        assertThat(env.getProperty("producer.source")).isEqualTo("support");
        assertThat(env.getProperty("producer.aggregator-url")).isEqualTo("http://127.0.0.1:8081");
        assertThat(env.getProperty("producer.service-token")).isEqualTo("support-token");
    }
}
