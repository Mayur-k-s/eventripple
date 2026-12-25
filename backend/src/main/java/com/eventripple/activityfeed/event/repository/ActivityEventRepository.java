package com.eventripple.activityfeed.event.repository;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ActivityEventRepository extends JpaRepository<ActivityEvent, Long> {

    Optional<ActivityEvent> findBySourceAndExternalId(String source, String externalId);
}
