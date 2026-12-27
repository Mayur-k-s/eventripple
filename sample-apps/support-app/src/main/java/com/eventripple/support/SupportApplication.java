package com.eventripple.support;

import com.eventripple.producer.config.ProducerApplicationRunner;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackages = {"com.eventripple.support", "com.eventripple.producer"})
@EntityScan(basePackages = "com.eventripple.producer")
@EnableJpaRepositories(basePackages = "com.eventripple.producer")
public class SupportApplication {

    public static void main(String[] args) {
        ProducerApplicationRunner.run(SupportApplication.class, "SUPPORT", 8093, args);
    }
}
