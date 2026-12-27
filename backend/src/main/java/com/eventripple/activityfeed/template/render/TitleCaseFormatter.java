package com.eventripple.activityfeed.template.render;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class TitleCaseFormatter implements TemplateValueFormatter {

    @Override
    public String name() {
        return "title";
    }

    @Override
    public String format(Object raw, String arg, ActivityEvent event, JsonNode data, EventPathResolver resolver) {
        String input = raw.toString();
        StringBuilder result = new StringBuilder(input.length());
        boolean nextUpper = true;
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if (Character.isWhitespace(ch)) {
                nextUpper = true;
                result.append(ch);
            } else if (nextUpper) {
                result.append(Character.toTitleCase(ch));
                nextUpper = false;
            } else {
                result.append(Character.toLowerCase(ch));
            }
        }
        return result.toString();
    }
}
