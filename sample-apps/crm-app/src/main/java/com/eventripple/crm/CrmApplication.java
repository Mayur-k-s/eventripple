package com.eventripple.crm;

import com.eventripple.producer.config.ProducerApplicationRunner;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackages = {"com.eventripple.crm", "com.eventripple.producer"})
@EntityScan(basePackages = "com.eventripple.producer")
@EnableJpaRepositories(basePackages = "com.eventripple.producer")
public class CrmApplication {

    public static void main(String[] args) {
        ProducerApplicationRunner.run(CrmApplication.class, "CRM", 8092, args);
    }
}
