package com.eventripple.hr;

import com.eventripple.hr.config.HrProperties;
import com.eventripple.producer.config.ProducerApplicationRunner;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackages = {"com.eventripple.hr", "com.eventripple.producer"})
@EntityScan(basePackages = {"com.eventripple.hr", "com.eventripple.producer"})
@EnableJpaRepositories(basePackages = {"com.eventripple.hr", "com.eventripple.producer"})
@EnableConfigurationProperties(HrProperties.class)
public class HrApplication {

    public static void main(String[] args) {
        ProducerApplicationRunner.run(HrApplication.class, "HR", 8095, args);
    }
}
