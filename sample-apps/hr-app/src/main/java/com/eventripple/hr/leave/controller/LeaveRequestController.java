package com.eventripple.hr.leave.controller;

import com.eventripple.hr.leave.dto.CreateLeaveRequestDto;
import com.eventripple.hr.leave.dto.LeaveDecisionRequestDto;
import com.eventripple.hr.leave.dto.LeaveRequestResponse;
import com.eventripple.hr.leave.service.LeaveRequestService;
import com.eventripple.producer.auth.dto.UserResponse;
import com.eventripple.producer.auth.service.ProducerAuthService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/leave-requests")
public class LeaveRequestController {

    private final LeaveRequestService leaveRequestService;
    private final ProducerAuthService authService;

    public LeaveRequestController(LeaveRequestService leaveRequestService, ProducerAuthService authService) {
        this.leaveRequestService = leaveRequestService;
        this.authService = authService;
    }

    @GetMapping
    public List<LeaveRequestResponse> list(Authentication authentication) {
        UserResponse currentUser = authService.getByEmail(authentication.getName());
        return leaveRequestService.listFor(currentUser);
    }

    @PostMapping
    public ResponseEntity<LeaveRequestResponse> create(
            @Valid @RequestBody CreateLeaveRequestDto request,
            Authentication authentication
    ) {
        UserResponse currentUser = authService.getByEmail(authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(leaveRequestService.create(request, currentUser));
    }

    @PostMapping("/{id}/approve")
    public LeaveRequestResponse approve(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) LeaveDecisionRequestDto request,
            Authentication authentication
    ) {
        UserResponse currentUser = authService.getByEmail(authentication.getName());
        return leaveRequestService.approve(id, request, currentUser);
    }

    @PostMapping("/{id}/reject")
    public LeaveRequestResponse reject(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) LeaveDecisionRequestDto request,
            Authentication authentication
    ) {
        UserResponse currentUser = authService.getByEmail(authentication.getName());
        return leaveRequestService.reject(id, request, currentUser);
    }
}
