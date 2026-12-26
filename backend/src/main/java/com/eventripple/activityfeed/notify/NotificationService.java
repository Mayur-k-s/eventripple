package com.eventripple.activityfeed.notify;

import com.eventripple.activityfeed.common.PageResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationService {

    private static final int MAX_PAGE_SIZE = 100;

    private final NotificationDeliveryRepository repository;

    public NotificationService(NotificationDeliveryRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public PageResponse<NotificationResponse> list(NotificationStatus status, int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        PageRequest pageable = PageRequest.of(page, size);
        Page<NotificationDelivery> result = (status == null)
                ? repository.findAllByOrderByIdDesc(pageable)
                : repository.findByStatusOrderByIdDesc(status, pageable);

        return new PageResponse<>(
                result.getContent().stream().map(this::toResponse).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    private NotificationResponse toResponse(NotificationDelivery entity) {
        return new NotificationResponse(
                entity.getId(),
                entity.getEvent().getId(),
                entity.getEvent().getSource(),
                entity.getEvent().getType(),
                entity.getMessage(),
                entity.getStatus(),
                entity.getAttempts(),
                entity.getNextAttemptAt(),
                entity.getLastError(),
                entity.getSentAt()
        );
    }
}
