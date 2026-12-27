package com.eventripple.crm;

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

class CrmApplicationConfigTest {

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
                                "CRM_DB_PASSWORD", "crm-secret",
                                "CRM_SERVICE_TOKEN", "crm-token"
                        )
                )
        );
        ProducerApplicationRunner.configureEnvironment(env, "CRM", 8092);

        assertThat(env.getProperty("spring.application.name")).isEqualTo("crm-app");
        assertThat(env.getProperty("server.port")).isEqualTo("8092");
        assertThat(env.getProperty("server.address")).isEqualTo("127.0.0.1");
        assertThat(env.getProperty("spring.datasource.url")).contains("/sample_crm?").contains("127.0.0.1:3308");
        assertThat(env.getProperty("spring.datasource.username")).isEqualTo("crm_app");
        assertThat(env.getProperty("spring.datasource.password")).isEqualTo("crm-secret");
        assertThat(env.getProperty("producer.source")).isEqualTo("crm");
        assertThat(env.getProperty("producer.aggregator-url")).isEqualTo("http://127.0.0.1:8081");
        assertThat(env.getProperty("producer.service-token")).isEqualTo("crm-token");
    }
}
