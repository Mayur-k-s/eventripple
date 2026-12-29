package com.eventripple.activityfeed.notify.repository;

import com.eventripple.activityfeed.notify.entity.NotificationDelivery;
import com.eventripple.activityfeed.notify.entity.NotificationStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface NotificationDeliveryRepository extends JpaRepository<NotificationDelivery, Long> {

    @EntityGraph(attributePaths = "event")
    Page<NotificationDelivery> findAllByOrderByIdDesc(Pageable pageable);

    @EntityGraph(attributePaths = "event")
    Page<NotificationDelivery> findByStatusOrderByIdDesc(NotificationStatus status, Pageable pageable);

    Optional<NotificationDelivery> findByEventId(Long eventId);
}
