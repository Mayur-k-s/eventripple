package com.eventripple.hr.role.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "hr_user_role")
public class HrUserRole {

    @Id
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 16)
    private HrRole role;

    @Column(name = "assigned_at", nullable = false)
    private Instant assignedAt;

    protected HrUserRole() {
    }

    public HrUserRole(Long userId, HrRole role, Instant assignedAt) {
        this.userId = userId;
        this.role = role;
        this.assignedAt = assignedAt;
    }

    public Long getUserId() {
        return userId;
    }

    public HrRole getRole() {
        return role;
    }

    public Instant getAssignedAt() {
        return assignedAt;
    }

    public void updateRole(HrRole role, Instant assignedAt) {
        this.role = role;
        this.assignedAt = assignedAt;
    }
}
