package com.eventripple.activityfeed.notify.service;

import com.eventripple.activityfeed.common.PageResponse;
import com.eventripple.activityfeed.notify.dto.NotificationResponse;
import com.eventripple.activityfeed.notify.entity.NotificationDelivery;
import com.eventripple.activityfeed.notify.entity.NotificationStatus;
import com.eventripple.activityfeed.notify.mapper.NotificationMapper;
import com.eventripple.activityfeed.notify.repository.NotificationDeliveryRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationService {

    private static final int MAX_PAGE_SIZE = 100;

    private final NotificationDeliveryRepository repository;
    private final NotificationMapper mapper;

    public NotificationService(NotificationDeliveryRepository repository, NotificationMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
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
                result.getContent().stream().map(mapper::toResponse).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }
}
