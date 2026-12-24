package com.example.shoppos.audit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class AuditPurgeJobTest {

    @Autowired
    private AuditRepository auditRepository;

    @Test
    void purgesOnlyLoginSuccessAndFailedOlderThanRetentionDays() {
        ZoneId zone = ZoneId.of("Africa/Cairo");
        Clock clock = Clock.fixed(Instant.parse("2026-12-17T03:00:00Z"), zone);
        LocalDateTime now = LocalDateTime.now(clock);

        AuditEntry oldSuccess = auditRepository.save(new AuditEntry(
                now.minusDays(91), "old_user", null, AuditAction.LOGIN_SUCCESS, null, null, null, null));
        AuditEntry oldFailed = auditRepository.save(new AuditEntry(
                now.minusDays(91), "old_bad", null, AuditAction.LOGIN_FAILED, null, null, null, null));
        AuditEntry recentSuccess = auditRepository.save(new AuditEntry(
                now.minusDays(89), "recent_user", null, AuditAction.LOGIN_SUCCESS, null, null, null, null));
        AuditEntry oldUserCreated = auditRepository.save(new AuditEntry(
                now.minusDays(200), "admin", 1L, AuditAction.USER_CREATED, "USER", 2L, "cashier", "role=CASHIER"));

        AuditPurgeJob job = new AuditPurgeJob(auditRepository, clock, 90);
        int deleted = job.purgeExpiredLogins();

        assertThat(deleted).isEqualTo(2);
        List<Long> remainingIds = auditRepository.findAll().stream().map(AuditEntry::getId).toList();
        assertThat(remainingIds).containsExactlyInAnyOrder(recentSuccess.getId(), oldUserCreated.getId());
        assertThat(remainingIds).doesNotContain(oldSuccess.getId(), oldFailed.getId());
    }

    @Test
    void purgesLoginLimitReachedOlderThanRetentionDaysOnly() {
        ZoneId zone = ZoneId.of("Africa/Cairo");
        Clock clock = Clock.fixed(Instant.parse("2026-12-17T03:00:00Z"), zone);
        LocalDateTime now = LocalDateTime.now(clock);

        AuditEntry oldLimit = auditRepository.save(new AuditEntry(
                now.minusDays(91), "old_limited", null, AuditAction.LOGIN_LIMIT_REACHED, null, null, null, null));
        AuditEntry recentLimit = auditRepository.save(new AuditEntry(
                now.minusDays(89), "recent_limited", null, AuditAction.LOGIN_LIMIT_REACHED, null, null, null, null));

        AuditPurgeJob job = new AuditPurgeJob(auditRepository, clock, 90);
        int deleted = job.purgeExpiredLogins();

        assertThat(deleted).isEqualTo(1);
        List<Long> remainingIds = auditRepository.findAll().stream().map(AuditEntry::getId).toList();
        assertThat(remainingIds).contains(recentLimit.getId());
        assertThat(remainingIds).doesNotContain(oldLimit.getId());
    }
}
