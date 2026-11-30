package com.example.shoppos.user;

import com.example.shoppos.common.web.BusinessRuleException;

import java.nio.charset.StandardCharsets;

public final class PasswordPolicy {

    public static final int MAX_BYTES = 72;
    public static final String TOO_LONG_MESSAGE =
            "Password is too long: it can use at most 72 bytes (letters outside English count as 2 bytes each).";

    private PasswordPolicy() {
    }

    /** Rejects passwords whose UTF-8 encoding exceeds BCrypt's 72-byte limit. */
    public static void validateMaxBytes(String password) {
        if (password != null && password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new BusinessRuleException(TOO_LONG_MESSAGE);
        }
    }
}
