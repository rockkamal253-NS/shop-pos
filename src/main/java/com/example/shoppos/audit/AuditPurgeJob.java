package com.example.shoppos.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@Component
public class AuditPurgeJob {

    private static final Logger log = LoggerFactory.getLogger(AuditPurgeJob.class);
    private static final List<AuditAction> LOGIN_ACTIONS = List.of(
            AuditAction.LOGIN_SUCCESS,
            AuditAction.LOGIN_FAILED,
            AuditAction.LOGIN_LIMIT_REACHED
    );
    private static final List<AuditAction> CART_ACTIONS = List.of(
            AuditAction.CART_ITEM_REMOVED,
            AuditAction.CART_CLEARED,
            AuditAction.CART_ABANDONED
    );

    /** The database refuses to delete younger rows (V9), so a shorter setting must not reach it. */
    private static final int MIN_LOGIN_DAYS = 90;
    private static final int MIN_CART_DAYS = 365;

    private final AuditRepository repository;
    private final Clock clock;
    private final int loginRetentionDays;
    private final int cartRetentionDays;

    public AuditPurgeJob(AuditRepository repository,
                       Clock clock,
                       @Value("${app.audit.login-retention-days:90}") int loginRetentionDays,
                       @Value("${app.audit.cart-retention-days:365}") int cartRetentionDays) {
        this.repository = repository;
        this.clock = clock;
        this.loginRetentionDays = atLeast(MIN_LOGIN_DAYS, loginRetentionDays, "login");
        this.cartRetentionDays = atLeast(MIN_CART_DAYS, cartRetentionDays, "cart");
    }

    private static int atLeast(int minimum, int days, String kind) {
        if (days < minimum) {
            log.warn("app.audit.{}-retention-days is {}, but the rows are kept for at least {} days", kind, days, minimum);
        }
        return Math.max(minimum, days);
    }

    @Scheduled(cron = "0 0 3 * * *", zone = "${app.timezone:Africa/Cairo}")
    @Transactional
    public int purgeExpired() {
        return purge("login", LOGIN_ACTIONS, loginRetentionDays) + purge("cart", CART_ACTIONS, cartRetentionDays);
    }

    private int purge(String kind, List<AuditAction> actions, int retentionDays) {
        LocalDateTime cutoff = LocalDateTime.now(clock).minusDays(retentionDays);
        int deleted = repository.deleteByActionInAndOccurredAtBefore(actions, cutoff);
        if (deleted > 0) {
            log.info("Purged {} expired {} audit entries older than {} days", deleted, kind, retentionDays);
        }
        return deleted;
    }
}
