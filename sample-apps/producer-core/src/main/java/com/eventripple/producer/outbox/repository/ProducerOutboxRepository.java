package com.eventripple.producer.outbox.repository;

import com.eventripple.producer.outbox.entity.ProducerOutboxEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface ProducerOutboxRepository extends JpaRepository<ProducerOutboxEntry, Long> {

    List<ProducerOutboxEntry> findTop50ByOrderByIdDesc();

    List<ProducerOutboxEntry> findByEventIdIn(Collection<String> eventIds);
}