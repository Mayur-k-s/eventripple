package com.eventripple.activityfeed.common;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

class MysqlErrorsTest {

    @Test
    void matchesOnlyTheSpecificDuplicateKey() {
        SQLException matching = new SQLException(
                "Duplicate entry 'billing-evt-1' for key 'activity_event.uq_activity_event_source_external_id'",
                "23000",
                MysqlErrors.DUPLICATE_KEY_ERROR
        );
        RuntimeException wrapped = new RuntimeException("outer", matching);

        assertThat(MysqlErrors.hasDuplicateKey(wrapped, "uq_activity_event_source_external_id")).isTrue();
        assertThat(MysqlErrors.hasDuplicateKey(wrapped, "uq_feed_template_event_type")).isFalse();
    }

    @Test
    void rejectsNonDuplicateOrBlankKey() {
        SQLException deadlock = new SQLException("Deadlock found", "40001", MysqlErrors.DEADLOCK_ERROR);
        assertThat(MysqlErrors.hasDuplicateKey(deadlock, "uq_activity_event_source_external_id")).isFalse();
        assertThat(MysqlErrors.hasDuplicateKey(deadlock, "")).isFalse();
    }

    @Test
    void matchesNestedErrorCode() {
        SQLException deadlock = new SQLException("Deadlock found", "40001", MysqlErrors.DEADLOCK_ERROR);
        RuntimeException wrapped = new RuntimeException("outer", deadlock);

        assertThat(MysqlErrors.hasErrorCode(wrapped, MysqlErrors.DEADLOCK_ERROR)).isTrue();
        assertThat(MysqlErrors.hasErrorCode(wrapped, MysqlErrors.DUPLICATE_KEY_ERROR)).isFalse();
    }
}