package com.eventripple.activityfeed.common;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class EventTypeValidator implements ConstraintValidator<ValidEventType, String> {

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        return isValidEventType(value);
    }

    public static boolean isValidEventType(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        int dots = 0;
        boolean atSegmentStart = true;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '.') {
                if (atSegmentStart) {
                    return false;
                }
                dots++;
                atSegmentStart = true;
            } else if (atSegmentStart) {
                if (c < 'a' || c > 'z') {
                    return false;
                }
                atSegmentStart = false;
            } else if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_')) {
                return false;
            }
        }
        return dots >= 1 && !atSegmentStart;
    }
}
