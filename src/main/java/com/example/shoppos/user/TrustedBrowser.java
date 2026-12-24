package com.example.shoppos.user;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Recognises a browser that has signed in as a given user before using an HMAC-SHA256
 * cookie keyed by that user's current password hash. It only separates failed-login
 * counters; it never signs anybody in or skips the password.
 */
final class TrustedBrowser {

    static final String COOKIE_PREFIX = "SHOPPOS_DEVICE_";
    private static final String REQUEST_ATTR = TrustedBrowser.class.getName() + ".TRUSTED";
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String MESSAGE_PREFIX = "shoppos-device:v1:";
    private static final HexFormat HEX = HexFormat.of();

    private TrustedBrowser() {
    }

    static String cookieName(Long userId) {
        return COOKIE_PREFIX + userId;
    }

    static String token(Long userId, String passwordHash) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(passwordHash.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            byte[] digest = mac.doFinal((MESSAGE_PREFIX + userId).getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not compute trusted-browser token", e);
        }
    }

    static boolean check(Long userId, String passwordHash) {
        HttpServletRequest request = currentRequest();
        boolean trusted = false;
        if (request != null && userId != null && passwordHash != null && !passwordHash.isEmpty()) {
            String supplied = readCookie(request, cookieName(userId));
            if (supplied != null && !supplied.isEmpty()) {
                byte[] expectedBytes = token(userId, passwordHash).getBytes(StandardCharsets.UTF_8);
                byte[] suppliedBytes = supplied.getBytes(StandardCharsets.UTF_8);
                trusted = MessageDigest.isEqual(expectedBytes, suppliedBytes);
            }
        }
        if (request != null) {
            request.setAttribute(REQUEST_ATTR, trusted);
        }
        return trusted;
    }

    static boolean currentAttemptTrusted() {
        HttpServletRequest request = currentRequest();
        if (request == null) {
            return false;
        }
        return Boolean.TRUE.equals(request.getAttribute(REQUEST_ATTR));
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            return servletAttrs.getRequest();
        }
        return null;
    }

    private static String readCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
