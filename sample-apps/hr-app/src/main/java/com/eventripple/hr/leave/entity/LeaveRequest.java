package com.eventripple.hr.leave.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

@Entity
@Table(name = "leave_request")
public class LeaveRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "employee_name", nullable = false, length = 255)
    private String employeeName;

    @Column(name = "days", nullable = false)
    private int days;

    @Enumerated(EnumType.STRING)
    @Column(name = "leave_type", nullable = false, length = 32)
    private LeaveType leaveType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private LeaveStatus status = LeaveStatus.PENDING;

    @Column(name = "requested_by_user_id", nullable = false)
    private Long requestedByUserId;

    @Column(name = "requested_by_name", nullable = false, length = 128)
    private String requestedByName;

    @Column(name = "requested_by_email", nullable = false, length = 190)
    private String requestedByEmail;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "decided_by_user_id")
    private Long decidedByUserId;

    @Column(name = "decided_by_name", length = 128)
    private String decidedByName;

    @Column(name = "decided_by_email", length = 190)
    private String decidedByEmail;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_note", length = 500)
    private String decisionNote;

    @Column(name = "request_event_id", nullable = false, unique = true, length = 128)
    private String requestEventId;

    @Column(name = "decision_event_id", unique = true, length = 128)
    private String decisionEventId;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected LeaveRequest() {
    }

    public LeaveRequest(
            String employeeName,
            int days,
            LeaveType leaveType,
            Long requestedByUserId,
            String requestedByName,
            String requestedByEmail,
            Instant requestedAt,
            String requestEventId
    ) {
        this.employeeName = employeeName;
        this.days = days;
        this.leaveType = leaveType;
        this.status = LeaveStatus.PENDING;
        this.requestedByUserId = requestedByUserId;
        this.requestedByName = requestedByName;
        this.requestedByEmail = requestedByEmail;
        this.requestedAt = requestedAt;
        this.requestEventId = requestEventId;
    }

    public void decide(
            LeaveStatus targetStatus,
            Long decidedByUserId,
            String decidedByName,
            String decidedByEmail,
            String decisionNote,
            String decisionEventId,
            Instant decidedAt
    ) {
        if (targetStatus != LeaveStatus.APPROVED && targetStatus != LeaveStatus.REJECTED) {
            throw new IllegalArgumentException("Decision must be APPROVED or REJECTED");
        }
        this.status = targetStatus;
        this.decidedByUserId = decidedByUserId;
        this.decidedByName = decidedByName;
        this.decidedByEmail = decidedByEmail;
        this.decisionNote = decisionNote;
        this.decisionEventId = decisionEventId;
        this.decidedAt = decidedAt;
    }

    public Long getId() {
        return id;
    }

    public String getEmployeeName() {
        return employeeName;
    }

    public int getDays() {
        return days;
    }

    public LeaveType getLeaveType() {
        return leaveType;
    }

    public LeaveStatus getStatus() {
        return status;
    }

    public Long getRequestedByUserId() {
        return requestedByUserId;
    }

    public String getRequestedByName() {
        return requestedByName;
    }

    public String getRequestedByEmail() {
        return requestedByEmail;
    }

    public Instant getRequestedAt() {
        return requestedAt;
    }

    public Long getDecidedByUserId() {
        return decidedByUserId;
    }

    public String getDecidedByName() {
        return decidedByName;
    }

    public String getDecidedByEmail() {
        return decidedByEmail;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public String getDecisionNote() {
        return decisionNote;
    }

    public String getRequestEventId() {
        return requestEventId;
    }

    public String getDecisionEventId() {
        return decisionEventId;
    }

    public long getVersion() {
        return version;
    }
}
