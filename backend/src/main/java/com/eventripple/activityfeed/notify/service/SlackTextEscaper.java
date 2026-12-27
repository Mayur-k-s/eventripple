package com.eventripple.activityfeed.notify.service;

public final class SlackTextEscaper {

    private SlackTextEscaper() {
    }

    public static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }
}
