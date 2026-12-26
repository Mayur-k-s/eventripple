package com.eventripple.activityfeed.maintenance;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class PartitionMaintenanceJob {

    private static final Logger log = LoggerFactory.getLogger(PartitionMaintenanceJob.class);
    private static final String LOCK_NAME = "eventripple_partition_maint";
    private static final DateTimeFormatter PARTITION_NAME_FMT = DateTimeFormatter.ofPattern("'p'yyyy_MM");
    private static final DateTimeFormatter BOUNDARY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-01 00:00:00.000");

    private final JdbcTemplate jdbcTemplate;
    private final MaintenanceProperties properties;
    private final Clock clock;

    public PartitionMaintenanceJob(JdbcTemplate jdbcTemplate, MaintenanceProperties properties, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${eventripple.maintenance.partition-interval-ms:86400000}")
    public void scheduledEnsurePartitions() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            ensureFuturePartitions();
        } catch (Exception ex) {
            log.warn("Partition maintenance tick failed: {}", ex.getClass().getSimpleName());
        }
    }

    public int ensureFuturePartitions() {
        Integer acquired = jdbcTemplate.queryForObject("SELECT GET_LOCK(?, 0)", Integer.class, LOCK_NAME);
        if (acquired == null || acquired != 1) {
            return 0;
        }
        try {
            Set<String> existing = new HashSet<>(jdbcTemplate.queryForList(
                    """
                    SELECT PARTITION_NAME
                    FROM information_schema.PARTITIONS
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME = 'feed_item'
                      AND PARTITION_NAME IS NOT NULL
                    """,
                    String.class
            ));

            YearMonth currentMonth = YearMonth.now(clock.withZone(ZoneOffset.UTC));
            List<YearMonth> missing = new ArrayList<>();
            for (int offset = 1; offset <= properties.getPartitionMonthsAhead(); offset++) {
                YearMonth target = currentMonth.plusMonths(offset);
                String name = target.format(PARTITION_NAME_FMT);
                if (!existing.contains(name)) {
                    missing.add(target);
                }
            }

            if (missing.isEmpty()) {
                return 0;
            }

            List<String> clauses = new ArrayList<>();
            for (YearMonth month : missing) {
                String name = month.format(PARTITION_NAME_FMT);
                String upperBound = month.plusMonths(1).atDay(1).atStartOfDay().format(BOUNDARY_FMT);
                clauses.add("PARTITION " + name + " VALUES LESS THAN ('" + upperBound + "')");
            }
            clauses.add("PARTITION p_future VALUES LESS THAN (MAXVALUE)");

            String sql = "ALTER TABLE feed_item REORGANIZE PARTITION p_future INTO ("
                    + String.join(", ", clauses) + ")";
            jdbcTemplate.execute(sql);
            log.info("Created {} future feed_item partition(s): {}", missing.size(), missing);
            return missing.size();
        } finally {
            jdbcTemplate.queryForObject("SELECT RELEASE_LOCK(?)", Integer.class, LOCK_NAME);
        }
    }
}
