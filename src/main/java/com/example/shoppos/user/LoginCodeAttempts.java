package com.example.shoppos.user;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Stops guessing of the 6 digits. Whoever gets this far knows the password, so this is stricter than
 * {@link LoginAttemptService}: after every 5 wrong codes a wait, each time twice as long, up to a day.
 * A browser that this user signed in with before is counted apart, so a stranger cannot lock the user out there.
 */
@Component
class LoginCodeAttempts {

    static final int MAX_WRONG = 5;
    private static final Duration LONGEST_WAIT = Duration.ofDays(1);

    private final Clock clock;
    private final Duration firstWait;
    /** Holds only users with a login code, so it stays small. */
    private final Map<Key, State> attempts = new HashMap<>();

    LoginCodeAttempts(Clock clock, @Value("${app.security.lock-minutes:10}") int lockMinutes) {
        this.clock = clock;
        this.firstWait = Duration.ofMinutes(lockMinutes);
    }

    /** Counts before the code is checked: many requests at the same moment get no extra tries. False = wait. */
    synchronized boolean start(Long userId, boolean trusted) {
        State state = attempts.computeIfAbsent(new Key(userId, trusted), k -> new State());
        Instant now = clock.instant();
        if (state.waitUntil != null && now.isBefore(state.waitUntil)) {
            return false;
        }
        state.waitUntil = null;
        state.count++;
        if (state.count % MAX_WRONG == 0) {
            int doublings = Math.min(state.count / MAX_WRONG - 1, 20);
            Duration wait = firstWait.multipliedBy(1L << doublings);
            state.waitUntil = now.plus(wait.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : wait);
        }
        return true;
    }

    synchronized boolean mustWait(Long userId, boolean trusted) {
        State state = attempts.get(new Key(userId, trusted));
        return state != null && state.waitUntil != null && clock.instant().isBefore(state.waitUntil);
    }

    synchronized void succeeded(Long userId, boolean trusted) {
        attempts.remove(new Key(userId, trusted));
    }

    synchronized void clear(Long userId) {
        attempts.remove(new Key(userId, true));
        attempts.remove(new Key(userId, false));
    }

    private record Key(Long userId, boolean trusted) {
    }

    private static final class State {
        private int count;
        private Instant waitUntil;
    }
}
