package com.example.shoppos.audit;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AuditServiceTest {

    @Mock
    private AuditRepository repository;

    @Mock
    private PlatformTransactionManager transactionManager;

    private MutableClock clock;
    private AuditService auditService;
    private ListAppender<ILoggingEvent> logAppender;
    private Logger auditLogger;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        clock = new MutableClock(Instant.parse("2026-12-17T10:00:00Z"), ZoneId.of("Africa/Cairo"));
        auditService = new AuditService(repository, clock, transactionManager);
        SecurityContextHolder.clearContext();

        auditLogger = (Logger) LoggerFactory.getLogger(AuditService.class);
        logAppender = new ListAppender<>();
        logAppender.start();
        auditLogger.addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        auditLogger.detachAppender(logAppender);
    }

    @Test
    void recordUsesSecurityContextActorWhenAuthenticated() {
        User user = new User("cashier1", "hash", "Cashier One", Role.CASHIER);
        ReflectionTestUtils.setField(user, "id", 7L);
        UserPrincipal principal = new UserPrincipal(user);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));

        auditService.record(AuditAction.PRODUCT_CREATED, "PRODUCT", 10L, "Coffee", "details");

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(repository).save(captor.capture());
        AuditEntry entry = captor.getValue();
        assertThat(entry.getActorUsername()).isEqualTo("cashier1");
        assertThat(entry.getActorId()).isEqualTo(7L);
        assertThat(entry.getAction()).isEqualTo(AuditAction.PRODUCT_CREATED);
        assertThat(entry.getTargetType()).isEqualTo("PRODUCT");
        assertThat(entry.getTargetId()).isEqualTo(10L);
        assertThat(entry.getTargetLabel()).isEqualTo("Coffee");
        assertThat(entry.getDetails()).isEqualTo("details");
    }

    @Test
    void recordUsesSystemWhenNoAuthentication() {
        auditService.record(AuditAction.SALE_VOIDED, "SALE", 5L, "Sale #5", "total=10.00 items=1");

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getActorUsername()).isEqualTo("system");
        assertThat(captor.getValue().getActorId()).isNull();
    }

    @Test
    void recordSanitizesAndTruncatesValues() {
        String longType = "T".repeat(50);
        String longLabel = "L".repeat(200);
        String longDetails = "D".repeat(1200);

        auditService.record(AuditAction.PRODUCT_UPDATED, longType, 1L, longLabel + "\nline2", longDetails + "\r\nsecret");

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(repository).save(captor.capture());
        AuditEntry entry = captor.getValue();
        assertThat(entry.getTargetType()).hasSize(AuditService.MAX_TARGET_TYPE_LENGTH);
        assertThat(entry.getTargetLabel()).hasSize(AuditService.MAX_TARGET_LABEL_LENGTH);
        assertThat(entry.getDetails()).hasSize(AuditService.MAX_DETAILS_LENGTH);

        auditService.recordLogin(AuditAction.LOGIN_FAILED, "bad\nuser\rname");
        ArgumentCaptor<AuditEntry> loginCaptor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(repository, times(2)).save(loginCaptor.capture());
        assertThat(loginCaptor.getValue().getActorUsername()).isEqualTo("bad_user_name");
    }

    @Test
    void recordLoginSwallowsRepositoryExceptionAndLogsError() {
        doThrow(new RuntimeException("DB down")).when(repository).save(any());

        auditService.recordLogin(AuditAction.LOGIN_SUCCESS, "admin");

        assertThat(logAppender.list)
                .anyMatch(e -> e.getLevel() == Level.ERROR && e.getFormattedMessage().contains("LOGIN_SUCCESS"));
    }

    @Test
    void loginFailedFloodGuardLimitsGlobalAndPerUserAndRecoversAfterMinute() {
        for (int i = 1; i <= 21; i++) {
            auditService.recordLogin(AuditAction.LOGIN_FAILED, "user" + i);
        }
        verify(repository, times(20)).save(any());
        assertThat(logAppender.list)
                .anyMatch(e -> e.getLevel() == Level.WARN
                        && e.getFormattedMessage().contains("login-failure rows suppressed in the last minute"));

        // Same username twice in a minute -> suppressed after advancing? Still in same minute:
        clock.advanceSeconds(61);
        auditService.recordLogin(AuditAction.LOGIN_FAILED, "repeat_user");
        auditService.recordLogin(AuditAction.LOGIN_FAILED, "repeat_user");
        // 20 from first minute + 1 for repeat_user = 21
        verify(repository, times(21)).save(any());

        // Success and limit reached are never suppressed even during a flood
        clock.advanceSeconds(61);
        for (int i = 1; i <= 20; i++) {
            auditService.recordLogin(AuditAction.LOGIN_FAILED, "flood" + i);
        }
        auditService.recordLogin(AuditAction.LOGIN_SUCCESS, "admin");
        auditService.recordLogin(AuditAction.LOGIN_LIMIT_REACHED, "victim");
        // 21 + 20 + 2 = 43
        verify(repository, times(43)).save(any());
    }

    @Test
    void loginLimitReachedIsRateLimitedSeparatelyFromFailedAndSuccess() {
        for (int i = 1; i <= 11; i++) {
            auditService.recordLogin(AuditAction.LOGIN_LIMIT_REACHED, "victim" + i);
        }
        verify(repository, times(10)).save(any());
        assertThat(logAppender.list)
                .anyMatch(e -> e.getLevel() == Level.WARN
                        && e.getFormattedMessage().contains("rows suppressed in the last minute"));

        // Reaching limit-reached cap does not suppress LOGIN_FAILED or LOGIN_SUCCESS
        auditService.recordLogin(AuditAction.LOGIN_FAILED, "other_user");
        auditService.recordLogin(AuditAction.LOGIN_SUCCESS, "admin");
        verify(repository, times(12)).save(any());

        // After 61 s it saves LOGIN_LIMIT_REACHED again
        clock.advanceSeconds(61);
        auditService.recordLogin(AuditAction.LOGIN_LIMIT_REACHED, "victim_after");
        verify(repository, times(13)).save(any());
    }

    private static final class MutableClock extends Clock {
        private Instant instant;
        private final ZoneId zone;

        private MutableClock(Instant instant, ZoneId zone) {
            this.instant = instant;
            this.zone = zone;
        }

        void advanceSeconds(long seconds) {
            instant = instant.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
