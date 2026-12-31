package com.eventripple.hr.common;

import com.eventripple.producer.record.service.RecordAccessPolicy;
import org.springframework.stereotype.Component;

@Component
public class HrRecordAccessPolicy implements RecordAccessPolicy {

    private static final String MESSAGE = "Use /api/leave-requests for HR leave workflow actions.";

    @Override
    public void checkWriteAllowed(String type) {
        throw new RecordAccessDeniedException(MESSAGE);
    }

    @Override
    public void checkReadAllowed() {
        throw new RecordAccessDeniedException(MESSAGE);
    }

    @Override
    public void checkOutboxReadAllowed() {
        throw new RecordAccessDeniedException(MESSAGE);
    }
}
