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

    private final AuditRepository repository;
    private final Clock clock;
    private final int loginRetentionDays;

    public AuditPurgeJob(AuditRepository repository,
                       Clock clock,
                       @Value("${app.audit.login-retention-days:90}") int loginRetentionDays) {
        this.repository = repository;
        this.clock = clock;
        this.loginRetentionDays = loginRetentionDays;
    }

    @Scheduled(cron = "0 0 3 * * *", zone = "${app.timezone:Africa/Cairo}")
    @Transactional
    public int purgeExpiredLogins() {
        LocalDateTime cutoff = LocalDateTime.now(clock).minusDays(loginRetentionDays);
        int deleted = repository.deleteByActionInAndOccurredAtBefore(LOGIN_ACTIONS, cutoff);
        if (deleted > 0) {
            log.info("Purged {} expired login audit entries older than {} days", deleted, loginRetentionDays);
        }
        return deleted;
    }
}
