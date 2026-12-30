package com.example.shoppos.audit;

import com.example.shoppos.common.SignedInUser;
import com.example.shoppos.common.web.LogSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    static final int MAX_ACTOR_USERNAME_LENGTH = 100;
    static final int MAX_TARGET_TYPE_LENGTH = 30;
    static final int MAX_TARGET_LABEL_LENGTH = 150;
    static final int MAX_DETAILS_LENGTH = 1000;
    static final int MAX_FAILED_PER_MINUTE = 20;
    static final int MAX_LIMIT_REACHED_PER_MINUTE = 10;
    static final int MAX_TRACKED_FAILED_USERS = 1000;

    private final AuditRepository repository;
    private final Clock clock;
    private final TransactionTemplate loginTxTemplate;

    private final Deque<Instant> recentFailedTimes = new ArrayDeque<>();
    private final Deque<Instant> recentLimitReachedTimes = new ArrayDeque<>();
    private final Map<String, Instant> lastFailedByUser = new LinkedHashMap<>(16, 0.75f, false);
    private Instant lastSuppressedWarnAt;
    private int suppressedCount;

    public AuditService(AuditRepository repository, Clock clock, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.clock = clock;
        this.loginTxTemplate = new TransactionTemplate(transactionManager);
        this.loginTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional
    public void record(AuditAction action, String targetType, Long targetId, String targetLabel, String details) {
        save(currentActor(), action, targetType, targetId, targetLabel, details);
    }

    /** For an event that belongs to a user who is not signed in to the current thread. Null means the system. */
    @Transactional
    public void recordFor(SignedInUser user, AuditAction action, String details) {
        Actor actor = user != null ? new Actor(user.getUsername(), user.getId()) : new Actor("system", null);
        save(actor, action, null, null, null, details);
    }

    private void save(Actor actor, AuditAction action, String targetType, Long targetId, String targetLabel, String details) {
        AuditEntry entry = new AuditEntry(
                LocalDateTime.now(clock),
                truncate(LogSanitizer.safe(actor.username()), MAX_ACTOR_USERNAME_LENGTH),
                actor.id(),
                action,
                sanitizeControlAndTruncate(targetType, MAX_TARGET_TYPE_LENGTH),
                targetId,
                sanitizeControlAndTruncate(targetLabel, MAX_TARGET_LABEL_LENGTH),
                sanitizeControlAndTruncate(details, MAX_DETAILS_LENGTH)
        );
        repository.save(entry);
    }

    public void recordLogin(AuditAction action, String username) {
        try {
            Instant now = clock.instant();
            String safeUsername = truncate(LogSanitizer.safe(username), MAX_ACTOR_USERNAME_LENGTH);
            if (action == AuditAction.LOGIN_FAILED && !allowFailedLogin(safeUsername, now)) {
                return;
            }
            if (action == AuditAction.LOGIN_LIMIT_REACHED && !allowLimitReached(now)) {
                return;
            }
            AuditEntry entry = new AuditEntry(
                    LocalDateTime.ofInstant(now, clock.getZone()),
                    safeUsername,
                    null,
                    action,
                    null,
                    null,
                    null,
                    null
            );
            loginTxTemplate.executeWithoutResult(status -> repository.save(entry));
        } catch (Exception e) {
            log.error("Failed to record login audit event {}: {}", action, e.getMessage(), e);
        }
    }

    private synchronized boolean allowFailedLogin(String safeUsername, Instant now) {
        Instant oneMinuteAgo = now.minus(1, ChronoUnit.MINUTES);
        pruneOlderThan(recentFailedTimes, oneMinuteAgo);
        flushSuppressedIfDue(oneMinuteAgo);

        String userKey = safeUsername.toLowerCase(Locale.ROOT);
        Instant lastForUser = lastFailedByUser.get(userKey);
        boolean userRateLimited = lastForUser != null && lastForUser.isAfter(oneMinuteAgo);
        boolean globalRateLimited = recentFailedTimes.size() >= MAX_FAILED_PER_MINUTE;

        if (userRateLimited || globalRateLimited) {
            recordSuppressed(now, oneMinuteAgo);
            return false;
        }

        recentFailedTimes.addLast(now);
        if (!lastFailedByUser.containsKey(userKey) && lastFailedByUser.size() >= MAX_TRACKED_FAILED_USERS) {
            String oldestKey = lastFailedByUser.keySet().iterator().next();
            lastFailedByUser.remove(oldestKey);
        }
        lastFailedByUser.put(userKey, now);
        return true;
    }

    private synchronized boolean allowLimitReached(Instant now) {
        Instant oneMinuteAgo = now.minus(1, ChronoUnit.MINUTES);
        pruneOlderThan(recentLimitReachedTimes, oneMinuteAgo);
        flushSuppressedIfDue(oneMinuteAgo);

        if (recentLimitReachedTimes.size() >= MAX_LIMIT_REACHED_PER_MINUTE) {
            recordSuppressed(now, oneMinuteAgo);
            return false;
        }

        recentLimitReachedTimes.addLast(now);
        return true;
    }

    private static void pruneOlderThan(Deque<Instant> timestamps, Instant cutoff) {
        while (!timestamps.isEmpty() && !timestamps.peekFirst().isAfter(cutoff)) {
            timestamps.pollFirst();
        }
    }

    private void flushSuppressedIfDue(Instant oneMinuteAgo) {
        if (suppressedCount > 0 && lastSuppressedWarnAt != null && !lastSuppressedWarnAt.isAfter(oneMinuteAgo)) {
            log.warn("Audit: {} login-failure rows suppressed in the last minute", suppressedCount);
            suppressedCount = 0;
            lastSuppressedWarnAt = null;
        }
    }

    private void recordSuppressed(Instant now, Instant oneMinuteAgo) {
        suppressedCount++;
        if (lastSuppressedWarnAt == null || !lastSuppressedWarnAt.isAfter(oneMinuteAgo)) {
            log.warn("Audit: {} login-failure rows suppressed in the last minute", suppressedCount);
            suppressedCount = 0;
            lastSuppressedWarnAt = now;
        }
    }

    private Actor currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated()) {
            Object principal = auth.getPrincipal();
            if (principal instanceof SignedInUser user) {
                return new Actor(user.getUsername(), user.getId());
            }
            String name = auth.getName();
            if (name != null && !"anonymousUser".equals(name)) {
                return new Actor(name, null);
            }
        }
        return new Actor("system", null);
    }

    private static String sanitizeControlAndTruncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String sanitized = value.replaceAll("[\\p{Cntrl}]", "_");
        return truncate(sanitized, maxLength);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    private record Actor(String username, Long id) {
    }
}
