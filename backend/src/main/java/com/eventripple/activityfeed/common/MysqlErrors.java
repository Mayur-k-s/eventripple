package com.eventripple.activityfeed.common;

import java.sql.SQLException;
import java.util.Locale;

public final class MysqlErrors {

    public static final int DUPLICATE_KEY_ERROR = 1062;
    public static final int DEADLOCK_ERROR = 1213;

    private MysqlErrors() {
    }

    public static boolean hasErrorCode(Throwable throwable, int errorCode) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SQLException sqlEx && sqlEx.getErrorCode() == errorCode) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    public static boolean hasDuplicateKey(Throwable throwable, String keyName) {
        if (keyName == null || keyName.isBlank()) {
            return false;
        }
        String normalizedKey = keyName.toLowerCase(Locale.ROOT);
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SQLException sqlEx
                    && sqlEx.getErrorCode() == DUPLICATE_KEY_ERROR
                    && sqlEx.getMessage() != null
                    && sqlEx.getMessage().toLowerCase(Locale.ROOT).contains(normalizedKey)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}