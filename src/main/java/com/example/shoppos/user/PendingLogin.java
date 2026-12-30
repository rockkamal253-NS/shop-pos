package com.example.shoppos.user;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import java.io.Serial;
import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;

/** The password was right and the code is still missing. Nobody is signed in yet: this only remembers who it was. */
record PendingLogin(String username, String passwordHash, Instant since) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
    private static final String ATTRIBUTE = PendingLogin.class.getName();
    private static final Duration MAX_AGE = Duration.ofMinutes(5);

    static void start(HttpServletRequest request, UserPrincipal user, Instant now) {
        request.getSession().setAttribute(ATTRIBUTE, new PendingLogin(user.getUsername(), user.getPassword(), now));
        request.changeSessionId();
    }

    /** Null when there is none, or when it is too old. */
    static PendingLogin find(HttpServletRequest request, Instant now) {
        HttpSession session = request.getSession(false);
        return session != null && session.getAttribute(ATTRIBUTE) instanceof PendingLogin pending
                && now.isBefore(pending.since.plus(MAX_AGE)) ? pending : null;
    }

    static void end(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.removeAttribute(ATTRIBUTE);
        }
    }
}
