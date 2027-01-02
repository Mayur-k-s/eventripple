CREATE TABLE hr_user_role (
    user_id BIGINT NOT NULL,
    role VARCHAR(16) NOT NULL,
    assigned_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    PRIMARY KEY (user_id),
    CONSTRAINT fk_hr_user_role_user FOREIGN KEY (user_id) REFERENCES producer_user (id),
    CONSTRAINT chk_hr_user_role_role CHECK (role IN ('EMPLOYEE', 'HR_ADMIN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE leave_request (
    id BIGINT NOT NULL AUTO_INCREMENT,
    employee_name VARCHAR(255) NOT NULL,
    days INT NOT NULL,
    leave_type VARCHAR(32) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    requested_by_user_id BIGINT NOT NULL,
    requested_by_name VARCHAR(128) NOT NULL,
    requested_by_email VARCHAR(190) NOT NULL,
    requested_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    decided_by_user_id BIGINT NULL,
    decided_by_name VARCHAR(128) NULL,
    decided_by_email VARCHAR(190) NULL,
    decided_at DATETIME(3) NULL,
    decision_note VARCHAR(500) NULL,
    request_event_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    decision_event_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uq_leave_request_request_event_id (request_event_id),
    UNIQUE KEY uq_leave_request_decision_event_id (decision_event_id),
    KEY idx_leave_request_status_requested_at (status, requested_at),
    KEY idx_leave_request_requester_requested_at (requested_by_user_id, requested_at),
    CONSTRAINT fk_leave_request_requested_by FOREIGN KEY (requested_by_user_id) REFERENCES producer_user (id),
    CONSTRAINT fk_leave_request_decided_by FOREIGN KEY (decided_by_user_id) REFERENCES producer_user (id),
    CONSTRAINT chk_leave_request_days CHECK (days >= 1 AND days <= 365),
    CONSTRAINT chk_leave_request_type CHECK (leave_type IN ('Annual', 'Sick', 'Casual')),
    CONSTRAINT chk_leave_request_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
