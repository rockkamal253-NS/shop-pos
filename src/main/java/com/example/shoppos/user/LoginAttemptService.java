package com.example.shoppos.user;

import com.example.shoppos.common.web.LogSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@Service
public class LoginAttemptService {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptService.class);
    private static final String TRUSTED_PREFIX = "T:";
    private static final String UNTRUSTED_PREFIX = "U:";
    private static final int ADMIN_THROTTLE_MAX_SECONDS = 300;

    private final Clock clock;
    private final int maxAttempts;
    private final int lockMinutes;
    private final int maxTrackedUsernames;
    private final int adminThrottleSeconds;
    private final Map<String, AttemptState> attempts = new LinkedHashMap<>(16, 0.75f, true);

    public LoginAttemptService(Clock clock,
                               int maxAttempts,
                               int lockMinutes) {
        this(clock, maxAttempts, lockMinutes, 10000, 5);
    }

    public LoginAttemptService(Clock clock,
                               int maxAttempts,
                               int lockMinutes,
                               int maxTrackedUsernames) {
        this(clock, maxAttempts, lockMinutes, maxTrackedUsernames, 5);
    }

    @Autowired
    public LoginAttemptService(Clock clock,
                               @Value("${app.security.max-login-attempts:5}") int maxAttempts,
                               @Value("${app.security.lock-minutes:10}") int lockMinutes,
                               @Value("${app.security.max-tracked-usernames:10000}") int maxTrackedUsernames,
                               @Value("${app.security.admin-throttle-seconds:5}") int adminThrottleSeconds) {
        if (maxAttempts < 1 || lockMinutes < 1 || maxTrackedUsernames < 1 || adminThrottleSeconds < 1) {
            throw new IllegalArgumentException(
                    "maxAttempts, lockMinutes, maxTrackedUsernames, and adminThrottleSeconds must be >= 1");
        }
        this.clock = clock;
        this.maxAttempts = maxAttempts;
        this.lockMinutes = lockMinutes;
        this.maxTrackedUsernames = maxTrackedUsernames;
        this.adminThrottleSeconds = adminThrottleSeconds;
    }

    public synchronized boolean isLocked(String rawUsername, Role role) {
        return isLocked(rawUsername, role, false);
    }

    public synchronized boolean isLocked(String rawUsername, Role role, boolean trusted) {
        if (rawUsername == null) {
            return false;
        }
        String key = key(rawUsername, trusted);
        AttemptState state = attempts.get(key);
        if (state == null) {
            return false;
        }
        Instant now = clock.instant();
        if (state.lockedUntil != null && !now.isBefore(state.lockedUntil)) {
            attempts.remove(key);
            return false;
        }
        if (role == Role.ADMIN) {
            return state.failureCount >= maxAttempts
                    && state.lastModified != null
                    && now.isBefore(state.lastModified.plusSeconds(adminThrottleWaitSeconds(state.failureCount)));
        }
        return state.lockedUntil != null && now.isBefore(state.lockedUntil);
    }

    public synchronized boolean loginFailed(String rawUsername) {
        return loginFailed(rawUsername, false);
    }

    public synchronized boolean loginFailed(String rawUsername, boolean trusted) {
        if (rawUsername == null) {
            return false;
        }
        String plain = normalize(rawUsername);
        String key = key(rawUsername, trusted);
        Instant now = clock.instant();
        AttemptState state = attempts.get(key);
        if (state == null) {
            if (attempts.size() >= maxTrackedUsernames) {
                evictOne(now);
            }
            state = new AttemptState();
            attempts.put(key, state);
        }

        if (state.lockedUntil != null && !now.isBefore(state.lockedUntil)) {
            state.failureCount = 0;
            state.lockedUntil = null;
        }
        state.failureCount++;
        state.lastModified = now;
        boolean limitReached = false;
        if (state.failureCount >= maxAttempts && state.lockedUntil == null) {
            state.lockedUntil = now.plus(lockMinutes, ChronoUnit.MINUTES);
            log.warn("Login failure limit reached for user '{}' ({} failed attempts); a cashier is locked until {}, an admin is throttled",
                    LogSanitizer.safe(plain), state.failureCount, state.lockedUntil);
            limitReached = true;
        }
        if (state.failureCount > 100
                && (state.lastGuessWarningAt == null || !now.isBefore(state.lastGuessWarningAt.plus(1, ChronoUnit.MINUTES)))) {
            log.warn("Possible guessing against user '{}'", LogSanitizer.safe(plain));
            state.lastGuessWarningAt = now;
        }
        return limitReached;
    }

    private void evictOne(Instant now) {
        String soonestKey = null;
        Instant soonestUntil = null;
        for (Iterator<Map.Entry<String, AttemptState>> it = attempts.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, AttemptState> entry = it.next();
            AttemptState s = entry.getValue();
            if (s.lockedUntil == null || !now.isBefore(s.lockedUntil)) {
                it.remove();
                return;
            }
            if (soonestUntil == null || s.lockedUntil.isBefore(soonestUntil)) {
                soonestUntil = s.lockedUntil;
                soonestKey = entry.getKey();
            }
        }
        if (soonestKey != null) {
            attempts.remove(soonestKey);
        }
    }

    public synchronized void loginSucceeded(String rawUsername) {
        if (rawUsername == null) {
            return;
        }
        attempts.remove(key(rawUsername, true));
        attempts.remove(key(rawUsername, false));
    }

    public synchronized void loginSucceeded(String rawUsername, boolean trusted) {
        if (rawUsername == null) {
            return;
        }
        attempts.remove(key(rawUsername, trusted));
    }

    synchronized void reset() {
        attempts.clear();
    }

    synchronized int trackedCount() {
        return attempts.size();
    }

    private long adminThrottleWaitSeconds(int failureCount) {
        int exponent = Math.min(failureCount - maxAttempts, 10);
        long wait = (long) adminThrottleSeconds << exponent;
        return Math.min(wait, ADMIN_THROTTLE_MAX_SECONDS);
    }

    private String key(String username, boolean trusted) {
        return (trusted ? TRUSTED_PREFIX : UNTRUSTED_PREFIX) + normalize(username);
    }

    private String normalize(String username) {
        return username.trim().toLowerCase(Locale.ROOT);
    }

    private static final class AttemptState {
        int failureCount;
        Instant lockedUntil;
        Instant lastModified;
        Instant lastGuessWarningAt;
    }
}
