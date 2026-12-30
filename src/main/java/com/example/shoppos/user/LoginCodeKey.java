package com.example.shoppos.user;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Protects the login codes in the database with a key that only the server settings hold, so a stolen backup
 * does not contain working codes. Without the key nobody can turn login codes on.
 */
@Component
class LoginCodeKey {

    private static final int MIN_LENGTH = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] encryptionKey;
    private final byte[] hashKey;

    LoginCodeKey(@Value("${app.security.code-key:}") String key, Environment environment) {
        String trimmed = key.trim();
        if (trimmed.isEmpty()) {
            encryptionKey = null;
            hashKey = null;
            return;
        }
        if (trimmed.length() < MIN_LENGTH) {
            throw new IllegalStateException("APP_SECURITY_CODEKEY is too short: it needs " + MIN_LENGTH + " or more characters");
        }
        if (trimmed.startsWith("dev-only") && environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("APP_SECURITY_CODEKEY must not be the development value");
        }
        encryptionKey = hmac(trimmed.getBytes(StandardCharsets.UTF_8), "shoppos-login-code:encrypt");
        hashKey = hmac(trimmed.getBytes(StandardCharsets.UTF_8), "shoppos-login-code:hash");
    }

    boolean isSet() {
        return encryptionKey != null;
    }

    String encrypt(Long userId, String secret) {
        byte[] iv = new byte[IV_BYTES];
        RANDOM.nextBytes(iv);
        byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, userId, iv, secret.getBytes(StandardCharsets.UTF_8));
        byte[] all = Arrays.copyOf(iv, iv.length + encrypted.length);
        System.arraycopy(encrypted, 0, all, iv.length, encrypted.length);
        return Base64.getEncoder().encodeToString(all);
    }

    /** Fails when the key was changed, or when the value belongs to another user. */
    String decrypt(Long userId, String value) {
        byte[] all = Base64.getDecoder().decode(value);
        byte[] secret = cipher(Cipher.DECRYPT_MODE, userId, Arrays.copyOf(all, IV_BYTES),
                Arrays.copyOfRange(all, IV_BYTES, all.length));
        return new String(secret, StandardCharsets.UTF_8);
    }

    String hash(Long userId, String backupCode) {
        return HexFormat.of().formatHex(hmac(required(hashKey), userId + ":" + backupCode));
    }

    private byte[] cipher(int mode, Long userId, byte[] iv, byte[] input) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(required(encryptionKey), "AES"), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(String.valueOf(userId).getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The login code cannot be read. Was APP_SECURITY_CODEKEY changed?", e);
        }
    }

    private static byte[] required(byte[] key) {
        if (key == null) {
            throw new IllegalStateException("APP_SECURITY_CODEKEY is not set");
        }
        return key;
    }

    private static byte[] hmac(byte[] key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is missing", e);
        }
    }
}
