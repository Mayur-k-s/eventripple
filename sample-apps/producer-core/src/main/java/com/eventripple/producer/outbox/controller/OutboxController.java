package com.eventripple.producer.outbox.controller;

import com.eventripple.producer.outbox.dto.OutboxResponse;
import com.eventripple.producer.outbox.service.OutboxService;
import com.eventripple.producer.record.service.RecordAccessPolicy;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/outbox")
public class OutboxController {

    private final OutboxService outboxService;
    private final List<RecordAccessPolicy> accessPolicies;

    public OutboxController(OutboxService outboxService, List<RecordAccessPolicy> accessPolicies) {
        this.outboxService = outboxService;
        this.accessPolicies = accessPolicies;
    }

    @GetMapping
    public List<OutboxResponse> listRecent() {
        for (RecordAccessPolicy policy : accessPolicies) {
            policy.checkOutboxReadAllowed();
        }
        return outboxService.listRecent();
    }
}