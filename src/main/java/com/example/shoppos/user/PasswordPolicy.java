package com.example.shoppos.user;

import com.example.shoppos.common.web.BusinessRuleException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class PasswordPolicy {

    public static final int CASHIER_MIN_LENGTH = 8;
    public static final int ADMIN_MIN_LENGTH = 12;
    public static final int MAX_LENGTH = 72;
    public static final int MAX_BYTES = 72;
    public static final String TOO_LONG_MESSAGE =
            "Password is too long: it can use at most 72 bytes (letters outside English count as 2 bytes each).";
    private static final String COMMON_PASSWORDS_RESOURCE = "/common-passwords.txt";
    private static final Set<String> COMMON_PASSWORDS = loadCommonPasswords();

    private PasswordPolicy() {
    }

    /**
     * Validates a new password against length, BCrypt byte limit, username,
     * common-password block list, and simple repetition/sequence rules.
     */
    public static void validate(String password, String username, Role role) {
        if (password == null || password.isBlank() || password.length() > MAX_LENGTH) {
            throw new BusinessRuleException("Password must be between 8 and 72 characters.");
        }
        validateMaxBytes(password);

        if (role == Role.ADMIN && password.length() < ADMIN_MIN_LENGTH) {
            throw new BusinessRuleException("Password must be at least 12 characters for an admin.");
        }
        if (password.length() < CASHIER_MIN_LENGTH) {
            throw new BusinessRuleException("Password must be between 8 and 72 characters.");
        }

        String lowerPassword = password.toLowerCase(Locale.ROOT);
        if (username != null) {
            String lowerUser = username.trim().toLowerCase(Locale.ROOT);
            if (!lowerUser.isEmpty() && (lowerPassword.equals(lowerUser)
                    || (lowerUser.length() >= 3 && lowerPassword.contains(lowerUser)))) {
                throw new BusinessRuleException("Password must not be or contain your username.");
            }
        }

        if (COMMON_PASSWORDS.contains(lowerPassword)) {
            throw new BusinessRuleException("That password is too easy to guess. Choose a less common one.");
        }

        if (isRepeatedOrSequence(lowerPassword)) {
            throw new BusinessRuleException("Password must not be a single repeated character or a simple sequence.");
        }
    }

    /** Rejects passwords whose UTF-8 encoding exceeds BCrypt's 72-byte limit. */
    public static void validateMaxBytes(String password) {
        if (password != null && password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new BusinessRuleException(TOO_LONG_MESSAGE);
        }
    }

    private static boolean isRepeatedOrSequence(String lowerPassword) {
        char first = lowerPassword.charAt(0);
        boolean allSame = true;
        boolean allAsc = true;
        boolean allDesc = true;
        for (int i = 1; i < lowerPassword.length(); i++) {
            char prev = lowerPassword.charAt(i - 1);
            char curr = lowerPassword.charAt(i);
            if (curr != first) {
                allSame = false;
            }
            if (curr - prev != 1) {
                allAsc = false;
            }
            if (curr - prev != -1) {
                allDesc = false;
            }
        }
        return allSame || allAsc || allDesc;
    }

    private static Set<String> loadCommonPasswords() {
        InputStream in = PasswordPolicy.class.getResourceAsStream(COMMON_PASSWORDS_RESOURCE);
        if (in == null) {
            throw new IllegalStateException("Missing " + COMMON_PASSWORDS_RESOURCE + " resource");
        }
        Set<String> words = new HashSet<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    words.add(trimmed.toLowerCase(Locale.ROOT));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load " + COMMON_PASSWORDS_RESOURCE, e);
        }
        return Set.copyOf(words);
    }
}
