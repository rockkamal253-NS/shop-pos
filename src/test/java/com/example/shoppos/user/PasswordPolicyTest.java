package com.example.shoppos.user;

import com.example.shoppos.common.web.BusinessRuleException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PasswordPolicyTest {

    @Test
    void accepts72AsciiCharacters() {
        assertDoesNotThrow(() -> PasswordPolicy.validateMaxBytes("a".repeat(72)));
    }

    @Test
    void accepts36ArabicLetters72Bytes() {
        assertDoesNotThrow(() -> PasswordPolicy.validateMaxBytes("\u0628".repeat(36)));
    }

    @Test
    void rejects37ArabicLetters74Bytes() {
        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validateMaxBytes("\u0628".repeat(37)));
        assertThat(ex.getMessage()).isEqualTo(
                "Password is too long: it can use at most 72 bytes (letters outside English count as 2 bytes each).");
    }

    @Test
    void rejects40ArabicLetters80Bytes() {
        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validateMaxBytes("\u0628".repeat(40)));
        assertThat(ex.getMessage()).isEqualTo(
                "Password is too long: it can use at most 72 bytes (letters outside English count as 2 bytes each).");
    }
}
