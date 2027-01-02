package com.eventripple.hr.role.dto;

import com.eventripple.hr.role.entity.HrRole;

public record HrUserResponse(
        Long id,
        String email,
        String displayName,
        HrRole role
) {
}
