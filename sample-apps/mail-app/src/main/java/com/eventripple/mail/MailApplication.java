package com.eventripple.mail;

import com.eventripple.producer.config.ProducerApplicationRunner;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackages = {"com.eventripple.mail", "com.eventripple.producer"})
@EntityScan(basePackages = "com.eventripple.producer")
@EnableJpaRepositories(basePackages = "com.eventripple.producer")
public class MailApplication {

    public static void main(String[] args) {
        ProducerApplicationRunner.run(MailApplication.class, "MAIL", 8094, args);
    }
}
