package com.eventripple.activityfeed.maintenance;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

@Component
public class OutboxCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(OutboxCleanupJob.class);
    private static final String LOCK_NAME = "eventripple_outbox_cleanup";

    private final JdbcTemplate jdbcTemplate;
    private final MaintenanceProperties properties;
    private final Clock clock;

    public OutboxCleanupJob(JdbcTemplate jdbcTemplate, MaintenanceProperties properties, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${eventripple.maintenance.outbox-cleanup-interval-ms:3600000}")
    public void scheduledCleanup() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            cleanupOldPublishedRows();
        } catch (Exception ex) {
            log.warn("Outbox cleanup tick failed: {}", ex.getClass().getSimpleName());
        }
    }

    public int cleanupOldPublishedRows() {
        Integer acquired = jdbcTemplate.queryForObject("SELECT GET_LOCK(?, 0)", Integer.class, LOCK_NAME);
        if (acquired == null || acquired != 1) {
            return 0;
        }
        try {
            LocalDateTime cutoffUtc = LocalDateTime.ofInstant(
                    Instant.now(clock)
                            .minus(Duration.ofDays(properties.getOutboxRetentionDays()))
                            .truncatedTo(ChronoUnit.MILLIS),
                    ZoneOffset.UTC
            );
            int batchSize = properties.getOutboxCleanupBatchSize();
            int totalDeleted = 0;
            int deleted;
            do {
                deleted = jdbcTemplate.update(
                        """
                        DELETE FROM outbox
                        WHERE published_at IS NOT NULL
                          AND published_at < ?
                        LIMIT ?
                        """,
                        cutoffUtc,
                        batchSize
                );
                totalDeleted += deleted;
            } while (deleted == batchSize);

            if (totalDeleted > 0) {
                log.info("Deleted {} published outbox row(s) older than {} days",
                        totalDeleted, properties.getOutboxRetentionDays());
            }
            return totalDeleted;
        } finally {
            jdbcTemplate.queryForObject("SELECT RELEASE_LOCK(?)", Integer.class, LOCK_NAME);
        }
    }
}
