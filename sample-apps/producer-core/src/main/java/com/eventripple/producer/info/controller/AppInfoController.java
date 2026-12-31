package com.eventripple.producer.info.controller;

import com.eventripple.producer.config.ProducerProperties;
import com.eventripple.producer.info.dto.AppInfoResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

@RestController
@RequestMapping("/api/app-info")
public class AppInfoController {

    private final ProducerProperties properties;

    public AppInfoController(ProducerProperties properties) {
        this.properties = properties;
    }

    @GetMapping
    public AppInfoResponse getAppInfo() {
        String source = properties.getSource();
        String displayName = switch (source.toLowerCase(Locale.ROOT)) {
            case "billing" -> "Billing";
            case "crm" -> "CRM";
            case "support" -> "Support";
            case "mail" -> "Mail";
            case "hr" -> "HR";
            default -> source.substring(0, 1).toUpperCase(Locale.ROOT) + source.substring(1);
        };
        return new AppInfoResponse(source, displayName);
    }
}
