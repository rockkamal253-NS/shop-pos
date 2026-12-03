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

    @Test
    void enforcesRoleSpecificMinimumLength() {
        assertDoesNotThrow(() -> PasswordPolicy.validate("Zq7xKp2m", "cashier1", Role.CASHIER));
        assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("Zq7xKp2", "cashier1", Role.CASHIER));

        BusinessRuleException adminShort = assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("Zq7xKp2mN9v", "admin_sec", Role.ADMIN));
        assertThat(adminShort.getMessage()).isEqualTo("Password must be at least 12 characters for an admin.");
        assertDoesNotThrow(() -> PasswordPolicy.validate("Zq7xKp2mN9vL", "admin_sec", Role.ADMIN));
    }

    @Test
    void rejectsUsernameEqualOrContainedForThreePlusChars() {
        assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("Cashier1", "cashier1", Role.CASHIER));
        assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("MyCASHIER1Pass", "cashier1", Role.CASHIER));
        assertDoesNotThrow(() -> PasswordPolicy.validate("abZq7xKp", "ab", Role.CASHIER));
    }

    @Test
    void rejectsCommonPasswordsCaseInsensitively() {
        BusinessRuleException ex1 = assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("PassWord123", "cashier1", Role.CASHIER));
        assertThat(ex1.getMessage()).isEqualTo("That password is too easy to guess. Choose a less common one.");

        assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("ADMIN123", "cashier1", Role.CASHIER));
        assertDoesNotThrow(() -> PasswordPolicy.validate("Zq7xKp2m", "cashier1", Role.CASHIER));
    }

    @Test
    void rejectsRepeatedCharAndSimpleSequences() {
        assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("aaaaaaaa", "cashier1", Role.CASHIER));
        assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("12345678", "cashier1", Role.CASHIER));
        assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("87654321", "cashier1", Role.CASHIER));
        assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("abcdefgh", "cashier1", Role.CASHIER));
    }

    @Test
    void enforcesMaxLengthAndMaxBytesInValidate() {
        assertDoesNotThrow(() -> PasswordPolicy.validate("a".repeat(71) + "b", "cashier1", Role.CASHIER));
        assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("a".repeat(72) + "b", "cashier1", Role.CASHIER));
        assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("\u0628\u062a".repeat(19), "cashier1", Role.CASHIER));
    }

    @Test
    void blankOrNullPasswordGivesExistingLengthMessage() {
        BusinessRuleException nullEx = assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate(null, "cashier1", Role.CASHIER));
        assertThat(nullEx.getMessage()).isEqualTo("Password must be between 8 and 72 characters.");

        BusinessRuleException blankEx = assertThrows(BusinessRuleException.class,
                () -> PasswordPolicy.validate("        ", "admin_sec", Role.ADMIN));
        assertThat(blankEx.getMessage()).isEqualTo("Password must be between 8 and 72 characters.");
    }
}
