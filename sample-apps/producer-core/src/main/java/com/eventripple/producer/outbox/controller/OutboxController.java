package com.eventripple.producer.outbox.controller;

import com.eventripple.producer.outbox.dto.OutboxResponse;
import com.eventripple.producer.outbox.service.OutboxService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/outbox")
public class OutboxController {

    private final OutboxService outboxService;

    public OutboxController(OutboxService outboxService) {
        this.outboxService = outboxService;
    }

    @GetMapping
    public List<OutboxResponse> listRecent() {
        return outboxService.listRecent();
    }
}