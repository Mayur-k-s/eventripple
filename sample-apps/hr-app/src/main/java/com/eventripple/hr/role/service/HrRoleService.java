package com.eventripple.hr.role.service;

import com.eventripple.hr.common.HrForbiddenException;
import com.eventripple.hr.role.entity.HrRole;
import com.eventripple.hr.role.entity.HrUserRole;
import com.eventripple.hr.role.repository.HrUserRoleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Service
public class HrRoleService {

    private final HrUserRoleRepository roleRepository;
    private final Clock clock;

    public HrRoleService(HrUserRoleRepository roleRepository, Clock clock) {
        this.roleRepository = roleRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public HrRole getRole(Long userId) {
        if (userId == null) {
            return HrRole.EMPLOYEE;
        }
        return roleRepository.findById(userId)
                .map(HrUserRole::getRole)
                .orElse(HrRole.EMPLOYEE);
    }

    @Transactional(readOnly = true)
    public boolean isApprover(Long userId) {
        return getRole(userId) == HrRole.HR_ADMIN;
    }

    @Transactional(readOnly = true)
    public void requireApprover(Long userId) {
        if (!isApprover(userId)) {
            throw new HrForbiddenException("Only an HR admin can approve or reject leave requests.");
        }
    }

    @Transactional
    public void ensureApproverRole(Long userId) {
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
        HrUserRole existing = roleRepository.findById(userId).orElse(null);
        if (existing == null) {
            roleRepository.saveAndFlush(new HrUserRole(userId, HrRole.HR_ADMIN, now));
        } else if (existing.getRole() != HrRole.HR_ADMIN) {
            existing.updateRole(HrRole.HR_ADMIN, now);
            roleRepository.saveAndFlush(existing);
        }
    }
}
