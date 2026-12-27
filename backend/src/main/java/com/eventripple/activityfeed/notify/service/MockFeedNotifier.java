package com.eventripple.activityfeed.notify.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "eventripple.notify.mode", havingValue = "mock", matchIfMissing = true)
public class MockFeedNotifier implements FeedNotifier {

    private static final Logger log = LoggerFactory.getLogger(MockFeedNotifier.class);

    @Override
    public void send(String message) {
        log.info("Mock notification delivered (length={})", message == null ? 0 : message.length());
    }
}
