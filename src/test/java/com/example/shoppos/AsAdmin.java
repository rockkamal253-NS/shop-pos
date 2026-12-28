package com.example.shoppos;

import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.util.function.Supplier;

/**
 * Runs one service call as an admin. For tests where {@code @WithMockUser} does not reach the call:
 * in another thread, or after a MockMvc request, which clears the signed-in user.
 */
public final class AsAdmin {

    private AsAdmin() {
    }

    public static void run(Runnable action) {
        get(() -> {
            action.run();
            return null;
        });
    }

    public static <T> T get(Supplier<T> action) {
        SecurityContext before = SecurityContextHolder.getContext();
        SecurityContextHolder.setContext(
                new SecurityContextImpl(new TestingAuthenticationToken("test-admin", null, "ROLE_ADMIN")));
        try {
            return action.get();
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }
}
