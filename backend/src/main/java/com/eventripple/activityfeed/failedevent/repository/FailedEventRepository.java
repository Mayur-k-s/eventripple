package com.eventripple.activityfeed.failedevent.repository;

import com.eventripple.activityfeed.failedevent.entity.FailedEvent;
import com.eventripple.activityfeed.failedevent.entity.FailedEventStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface FailedEventRepository extends JpaRepository<FailedEvent, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM FailedEvent f WHERE f.id = :id")
    Optional<FailedEvent> findByIdForUpdate(@Param("id") Long id);

    Optional<FailedEvent> findByEventId(Long eventId);

    Page<FailedEvent> findAllByOrderByFailedAtDescIdDesc(Pageable pageable);

    Page<FailedEvent> findByStatusOrderByFailedAtDescIdDesc(FailedEventStatus status, Pageable pageable);
}
