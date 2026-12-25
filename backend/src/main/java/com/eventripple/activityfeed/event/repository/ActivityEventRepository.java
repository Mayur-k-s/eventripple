package com.eventripple.activityfeed.event.repository;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ActivityEventRepository extends JpaRepository<ActivityEvent, Long> {

    Optional<ActivityEvent> findBySourceAndExternalId(String source, String externalId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM ActivityEvent e WHERE e.id = :id")
    Optional<ActivityEvent> findByIdForUpdate(@Param("id") Long id);
}
