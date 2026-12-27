package com.eventripple.producer.outbox;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProducerOutboxRepository extends JpaRepository<ProducerOutboxEntry, Long> {

    List<ProducerOutboxEntry> findTop50ByOrderByIdDesc();
}