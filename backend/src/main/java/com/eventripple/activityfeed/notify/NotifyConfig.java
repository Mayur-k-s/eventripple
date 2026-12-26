package com.eventripple.activityfeed.notify;

import com.eventripple.activityfeed.config.SlackProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SlackProperties.class)
public class NotifyConfig {
}
