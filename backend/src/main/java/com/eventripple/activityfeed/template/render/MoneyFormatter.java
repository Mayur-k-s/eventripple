package com.eventripple.activityfeed.template.render;

import com.eventripple.activityfeed.event.entity.ActivityEvent;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Currency;
import java.util.Locale;

@Component
public class MoneyFormatter implements TemplateValueFormatter {

    private static final Locale INDIA_LOCALE = Locale.of("en", "IN");

    @Override
    public String name() {
        return "money";
    }

    @Override
    public String format(Object raw, String currencyPath, ActivityEvent event, JsonNode data, EventPathResolver resolver) {
        BigDecimal amount;
        try {
            amount = raw instanceof BigDecimal bd ? bd : new BigDecimal(raw.toString());
        } catch (NumberFormatException ex) {
            return raw.toString();
        }

        String currencyCode = resolveCurrencyCode(currencyPath, event, data, resolver);
        NumberFormat nf = createNumberFormat(currencyCode);

        boolean isWhole = amount.stripTrailingZeros().scale() <= 0;
        nf.setMinimumFractionDigits(isWhole ? 0 : 2);
        nf.setMaximumFractionDigits(Math.max(2, amount.stripTrailingZeros().scale()));
        return nf.format(amount);
    }

    private String resolveCurrencyCode(
            String currencyPath,
            ActivityEvent event,
            JsonNode data,
            EventPathResolver resolver
    ) {
        if (currencyPath == null || currencyPath.isBlank()) {
            return null;
        }
        Object resolvedCurrency = resolver.resolvePath(currencyPath, event, data);
        if (resolvedCurrency == null) {
            return null;
        }
        return resolvedCurrency.toString().trim().toUpperCase(Locale.ROOT);
    }

    private NumberFormat createNumberFormat(String currencyCode) {
        if (currencyCode == null || currencyCode.isBlank()) {
            return NumberFormat.getNumberInstance(INDIA_LOCALE);
        }
        NumberFormat nf = NumberFormat.getCurrencyInstance(INDIA_LOCALE);
        try {
            nf.setCurrency(Currency.getInstance(currencyCode));
            return nf;
        } catch (IllegalArgumentException ignored) {
            return NumberFormat.getNumberInstance(INDIA_LOCALE);
        }
    }
}
