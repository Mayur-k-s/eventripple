package com.eventripple.billing;

import com.eventripple.producer.config.ProducerApplicationRunner;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackages = {"com.eventripple.billing", "com.eventripple.producer"})
@EntityScan(basePackages = "com.eventripple.producer")
@EnableJpaRepositories(basePackages = "com.eventripple.producer")
public class BillingApplication {

    public static void main(String[] args) {
        ProducerApplicationRunner.run(BillingApplication.class, "BILLING", 8091, args);
    }
}
