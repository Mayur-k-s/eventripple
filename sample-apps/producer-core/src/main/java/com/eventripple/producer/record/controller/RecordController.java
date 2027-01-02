package com.eventripple.producer.record.controller;

import com.eventripple.producer.auth.service.ProducerAuthService;
import com.eventripple.producer.record.dto.CreateRecordRequest;
import com.eventripple.producer.record.dto.RecordCreatedResponse;
import com.eventripple.producer.record.dto.RecordResponse;
import com.eventripple.producer.record.service.RecordAccessPolicy;
import com.eventripple.producer.record.service.RecordService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/records")
public class RecordController {

    private final RecordService recordService;
    private final ProducerAuthService authService;
    private final List<RecordAccessPolicy> accessPolicies;

    public RecordController(
            RecordService recordService,
            ProducerAuthService authService,
            List<RecordAccessPolicy> accessPolicies
    ) {
        this.recordService = recordService;
        this.authService = authService;
        this.accessPolicies = accessPolicies;
    }

    @PostMapping
    public ResponseEntity<RecordCreatedResponse> create(
            @Valid @RequestBody CreateRecordRequest request,
            Authentication authentication
    ) {
        for (RecordAccessPolicy policy : accessPolicies) {
            policy.checkWriteAllowed(request.type());
        }
        CreateRecordRequest effective = request;
        if ((request.actor() == null || request.actor().isBlank()) && authentication != null) {
            String displayName = authService.getByEmail(authentication.getName()).displayName();
            effective = new CreateRecordRequest(
                    request.type(),
                    request.subject(),
                    displayName,
                    request.actorId(),
                    request.occurredAt(),
                    request.data()
            );
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(recordService.create(effective));
    }

    @GetMapping
    public List<RecordResponse> listRecent() {
        for (RecordAccessPolicy policy : accessPolicies) {
            policy.checkReadAllowed();
        }
        return recordService.listRecent();
    }
}