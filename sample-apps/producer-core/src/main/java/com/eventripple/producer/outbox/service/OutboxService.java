package com.eventripple.producer.outbox.service;

import com.eventripple.producer.outbox.dto.OutboxResponse;
import com.eventripple.producer.outbox.mapper.OutboxMapper;
import com.eventripple.producer.outbox.repository.ProducerOutboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class OutboxService {

    private final ProducerOutboxRepository repository;
    private final OutboxMapper mapper;

    public OutboxService(ProducerOutboxRepository repository, OutboxMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<OutboxResponse> listRecent() {
        return repository.findTop50ByOrderByIdDesc().stream()
                .map(mapper::toResponse)
                .toList();
    }
}
