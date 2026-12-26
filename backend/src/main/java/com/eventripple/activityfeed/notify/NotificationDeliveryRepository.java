package com.eventripple.activityfeed.notify;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationDeliveryRepository extends JpaRepository<NotificationDelivery, Long> {

    @EntityGraph(attributePaths = "event")
    Page<NotificationDelivery> findAllByOrderByIdDesc(Pageable pageable);

    @EntityGraph(attributePaths = "event")
    Page<NotificationDelivery> findByStatusOrderByIdDesc(NotificationStatus status, Pageable pageable);
}
