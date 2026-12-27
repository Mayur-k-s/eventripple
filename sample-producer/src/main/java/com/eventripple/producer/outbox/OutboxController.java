package com.eventripple.producer.outbox;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/outbox")
public class OutboxController {

    private final ProducerOutboxRepository repository;

    public OutboxController(ProducerOutboxRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<OutboxResponse> listRecent() {
        return repository.findTop50ByOrderByIdDesc().stream()
                .map(e -> new OutboxResponse(
                        e.getId(),
                        e.getRecordId(),
                        e.getEventId(),
                        e.getStatus(),
                        e.getAttempts(),
                        e.getNextAttemptAt(),
                        e.getLastError(),
                        e.getSentAt(),
                        e.getCreatedAt()
                ))
                .toList();
    }
}