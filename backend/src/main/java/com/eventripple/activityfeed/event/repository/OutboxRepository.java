package com.eventripple.activityfeed.event.repository;

import com.eventripple.activityfeed.event.entity.OutboxEntry;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OutboxRepository extends JpaRepository<OutboxEntry, Long> {
}
