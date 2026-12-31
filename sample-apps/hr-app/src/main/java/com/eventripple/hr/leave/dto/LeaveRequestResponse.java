package com.eventripple.hr.leave.dto;

import com.eventripple.hr.leave.entity.LeaveStatus;
import com.eventripple.hr.leave.entity.LeaveType;

import java.time.Instant;

public record LeaveRequestResponse(
        Long id,
        String employeeName,
        int days,
        LeaveType leaveType,
        LeaveStatus status,
        Long requestedByUserId,
        String requestedByName,
        String requestedByEmail,
        Instant requestedAt,
        String decidedByName,
        Instant decidedAt,
        String decisionNote,
        String requestEventId,
        String requestDeliveryStatus,
        String requestLastError,
        String decisionEventId,
        String decisionDeliveryStatus,
        String decisionLastError
) {
}
