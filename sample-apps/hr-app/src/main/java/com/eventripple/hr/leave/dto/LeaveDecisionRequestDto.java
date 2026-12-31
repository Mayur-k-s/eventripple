package com.eventripple.hr.leave.dto;

import jakarta.validation.constraints.Size;

public record LeaveDecisionRequestDto(
        @Size(max = 500, message = "Decision note must be at most 500 characters.")
        String note
) {
}
