package com.example.shoppos.audit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@WithMockUser(roles = "ADMIN")
class AuditLogServiceTest {

    @Autowired
    private AuditRepository auditRepository;

    @Autowired
    private AuditLogService auditLogService;

    @BeforeEach
    void setUp() {
        auditRepository.deleteAll();
    }

    private AuditEntry save(LocalDateTime time, String user, AuditAction action, String targetType, Long targetId, String label, String details) {
        return auditRepository.saveAndFlush(new AuditEntry(time, user, null, action, targetType, targetId, label, details));
    }

    @Test
    void noFilterReturnsAll() {
        save(LocalDateTime.of(2026, 12, 1, 10, 0), "alice", AuditAction.LOGIN_SUCCESS, null, null, null, null);
        save(LocalDateTime.of(2026, 12, 2, 10, 0), "bob", AuditAction.SALE_VOIDED, "SALE", 1L, "Sale #1", "Mistake");

        Page<AuditEntry> page = auditLogService.search(new AuditFilterForm(), 0);
        assertThat(page.getTotalElements()).isEqualTo(2);
    }

    @Test
    void dateRangeIncludesStartOfFromAndEndOfToAndExcludesNextDayMidnight() {
        LocalDate from = LocalDate.of(2026, 12, 10);
        LocalDate to = LocalDate.of(2026, 12, 12);

        AuditEntry before = save(from.atStartOfDay().minusSeconds(1), "alice", AuditAction.LOGIN_SUCCESS, null, null, null, "before");
        AuditEntry atStart = save(from.atStartOfDay(), "alice", AuditAction.LOGIN_SUCCESS, null, null, null, "atStart");
        AuditEntry atEnd = save(to.atTime(23, 59, 0), "alice", AuditAction.LOGIN_SUCCESS, null, null, null, "atEnd");
        AuditEntry nextDay = save(to.plusDays(1).atStartOfDay(), "alice", AuditAction.LOGIN_SUCCESS, null, null, null, "nextDay");

        AuditFilterForm filter = new AuditFilterForm();
        filter.setFrom(from);
        filter.setTo(to);

        Page<AuditEntry> page = auditLogService.search(filter, 0);
        assertThat(page.getContent()).extracting(AuditEntry::getId)
                .containsExactly(atEnd.getId(), atStart.getId())
                .doesNotContain(before.getId(), nextDay.getId());
    }

    @Test
    void userFilterIgnoresCaseAndSpacesAndRequiresExactMatch() {
        AuditEntry alice = save(LocalDateTime.of(2026, 12, 10, 9, 0), "Alice", AuditAction.LOGIN_SUCCESS, null, null, null, null);
        save(LocalDateTime.of(2026, 12, 10, 10, 0), "alice2", AuditAction.LOGIN_SUCCESS, null, null, null, null);

        AuditFilterForm filter = new AuditFilterForm();
        filter.setUser("  aLiCe  ");

        Page<AuditEntry> page = auditLogService.search(filter, 0);
        assertThat(page.getContent()).extracting(AuditEntry::getId).containsExactly(alice.getId());
    }

    @Test
    void actionFilterReturnsOnlyMatchingAction() {
        save(LocalDateTime.of(2026, 12, 10, 9, 0), "alice", AuditAction.LOGIN_SUCCESS, null, null, null, null);
        AuditEntry voided = save(LocalDateTime.of(2026, 12, 10, 10, 0), "alice", AuditAction.SALE_VOIDED, "SALE", 5L, "Sale #5", "Void");

        AuditFilterForm filter = new AuditFilterForm();
        filter.setAction(AuditAction.SALE_VOIDED);

        Page<AuditEntry> page = auditLogService.search(filter, 0);
        assertThat(page.getContent()).extracting(AuditEntry::getId).containsExactly(voided.getId());
    }

    @Test
    void allFiltersTogether() {
        LocalDate day = LocalDate.of(2026, 12, 10);
        AuditEntry match = save(day.atTime(12, 0), "admin", AuditAction.PRODUCT_UPDATED, "PRODUCT", 2L, "Milk", "Price");
        save(day.atTime(12, 0), "other", AuditAction.PRODUCT_UPDATED, "PRODUCT", 2L, "Milk", "Price");
        save(day.atTime(12, 0), "admin", AuditAction.PRODUCT_CREATED, "PRODUCT", 3L, "Bread", null);
        save(day.minusDays(1).atTime(12, 0), "admin", AuditAction.PRODUCT_UPDATED, "PRODUCT", 2L, "Milk", "Price");

        AuditFilterForm filter = new AuditFilterForm();
        filter.setFrom(day);
        filter.setTo(day);
        filter.setUser(" ADMIN ");
        filter.setAction(AuditAction.PRODUCT_UPDATED);

        Page<AuditEntry> page = auditLogService.search(filter, 0);
        assertThat(page.getContent()).extracting(AuditEntry::getId).containsExactly(match.getId());
    }

    @Test
    void sameTimestampOrdersByNewestIdFirst() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 10, 12, 0);
        AuditEntry first = save(t, "alice", AuditAction.LOGIN_SUCCESS, null, null, null, "1");
        AuditEntry second = save(t, "alice", AuditAction.LOGIN_SUCCESS, null, null, null, "2");

        Page<AuditEntry> page = auditLogService.search(new AuditFilterForm(), 0);
        assertThat(page.getContent()).extracting(AuditEntry::getId)
                .containsExactly(second.getId(), first.getId());
    }

    @Test
    void fiftyOneRowsMakeTwoPagesAndNegativePageShowsFirst() {
        LocalDateTime base = LocalDateTime.of(2026, 12, 10, 10, 0);
        for (int i = 0; i < 51; i++) {
            save(base.plusMinutes(i), "alice", AuditAction.LOGIN_SUCCESS, null, null, null, "row " + i);
        }

        Page<AuditEntry> page0 = auditLogService.search(new AuditFilterForm(), 0);
        assertThat(page0.getTotalPages()).isEqualTo(2);
        assertThat(page0.getContent()).hasSize(50);

        Page<AuditEntry> page1 = auditLogService.search(new AuditFilterForm(), 1);
        assertThat(page1.getContent()).hasSize(1);

        Page<AuditEntry> negPage = auditLogService.search(new AuditFilterForm(), -3);
        assertThat(negPage.getNumber()).isEqualTo(0);
        assertThat(negPage.getContent()).hasSize(50);
    }

    @Test
    void actionLabelsAreHumanReadableAndNeverBlank() {
        assertThat(AuditAction.SALE_VOIDED.label()).isEqualTo("Sale voided");
        assertThat(AuditAction.LOGIN_SUCCESS.label()).isEqualTo("Login success");
        for (AuditAction action : AuditAction.values()) {
            assertThat(action.label()).isNotBlank();
        }
    }
}
