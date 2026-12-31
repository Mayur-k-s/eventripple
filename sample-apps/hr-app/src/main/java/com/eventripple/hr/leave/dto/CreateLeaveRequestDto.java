package com.eventripple.hr.leave.dto;

import com.eventripple.hr.leave.entity.LeaveType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateLeaveRequestDto(
        @NotBlank(message = "Employee name is required.")
        @Size(max = 255, message = "Employee name must be at most 255 characters.")
        String employeeName,

        @Min(value = 1, message = "Days must be at least 1.")
        @Max(value = 365, message = "Days must be at most 365.")
        int days,

        @NotNull(message = "Leave type is required.")
        LeaveType leaveType
) {
}
