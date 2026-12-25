package com.eventripple.activityfeed.template.repository;

import com.eventripple.activityfeed.template.entity.FeedTemplate;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface FeedTemplateRepository extends JpaRepository<FeedTemplate, Long> {

    Optional<FeedTemplate> findByEventType(String eventType);
}
