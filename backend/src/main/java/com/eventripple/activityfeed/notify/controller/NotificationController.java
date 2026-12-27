package com.eventripple.activityfeed.notify.controller;

import com.eventripple.activityfeed.common.PageResponse;
import com.eventripple.activityfeed.notify.dto.NotificationResponse;
import com.eventripple.activityfeed.notify.entity.NotificationStatus;
import com.eventripple.activityfeed.notify.service.NotificationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public PageResponse<NotificationResponse> list(
            @RequestParam(required = false) NotificationStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return notificationService.list(status, page, size);
    }
}
