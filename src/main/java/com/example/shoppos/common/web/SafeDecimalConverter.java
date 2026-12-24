package com.example.shoppos.common.web;

import org.springframework.core.convert.converter.Converter;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;

import java.beans.PropertyEditorSupport;
import java.math.BigDecimal;

/**
 * Replaces Spring's default String-to-BigDecimal conversion so huge numbers or extreme exponents
 * are rejected before parsing or any calculation.
 *
 * Also registers the same logic as a custom {@link java.beans.PropertyEditor} via {@link InitBinder}
 * because Spring's {@code TypeConverterDelegate} otherwise falls back to the default
 * {@code CustomNumberEditor} whenever a {@link Converter} rejects a value.
 */
@ControllerAdvice
public class SafeDecimalConverter implements Converter<String, BigDecimal> {

    static final int MAX_LENGTH = 40;
    static final int MAX_ABS_SCALE = 20;
    static final long MAX_INTEGER_DIGITS = 20L;

    @InitBinder
    public void registerSafeBigDecimalEditor(WebDataBinder binder) {
        binder.registerCustomEditor(BigDecimal.class, new PropertyEditorSupport() {
            @Override
            public void setAsText(String text) {
                setValue(convert(text));
            }
        });
    }

    @Override
    public BigDecimal convert(String source) {
        if (source == null) {
            return null;
        }
        String trimmed = StringUtils.trimAllWhitespace(source);
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Number is too long.");
        }
        BigDecimal value = new BigDecimal(trimmed);
        int scale = value.scale();
        long integerDigits = (long) value.precision() - (long) scale;
        if (scale > MAX_ABS_SCALE || scale < -MAX_ABS_SCALE || integerDigits > MAX_INTEGER_DIGITS) {
            throw new IllegalArgumentException("Number is out of range.");
        }
        return value;
    }
}
