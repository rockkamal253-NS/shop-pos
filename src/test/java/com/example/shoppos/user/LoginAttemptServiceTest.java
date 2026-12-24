package com.example.shoppos.user;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LoginAttemptServiceTest {

    private MutableClock clock;
    private LoginAttemptService service;
    private ListAppender<ILoggingEvent> listAppender;
    private Logger logbackLogger;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-11-22T10:00:00Z"), ZoneId.of("UTC"));
        service = new LoginAttemptService(clock, 5, 10);
    }

    @AfterEach
    void tearDown() {
        if (logbackLogger != null && listAppender != null) {
            logbackLogger.detachAppender(listAppender);
        }
    }

    @Test
    void fourFailuresNotLocked() {
        for (int i = 0; i < 4; i++) {
            service.loginFailed("user1");
        }
        assertThat(service.isLocked("user1", Role.CASHIER)).isFalse();
    }

    @Test
    void fifthFailureLocks() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("user1");
        }
        assertThat(service.isLocked("user1", Role.CASHIER)).isTrue();
    }

    @Test
    void lockedJustBeforeLockEndsAndUnlockedAfter() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("user1");
        }
        assertThat(service.isLocked("user1", Role.CASHIER)).isTrue();

        clock.advance(Duration.ofMinutes(9).plusSeconds(59));
        assertThat(service.isLocked("user1", Role.CASHIER)).isTrue();

        clock.advance(Duration.ofSeconds(2));
        assertThat(service.isLocked("user1", Role.CASHIER)).isFalse();
    }

    @Test
    void successResetsCount() {
        for (int i = 0; i < 4; i++) {
            service.loginFailed("user1");
        }
        service.loginSucceeded("user1");

        service.loginFailed("user1");
        assertThat(service.isLocked("user1", Role.CASHIER)).isFalse();
    }

    @Test
    void caseAndWhitespaceNormalized() {
        service.loginFailed("Admin");
        service.loginFailed("admin ");
        service.loginFailed(" ADMIN");
        service.loginFailed("  admin  ");
        service.loginFailed("admin");

        assertThat(service.isLocked("admin", Role.CASHIER)).isTrue();
        assertThat(service.isLocked("ADMIN", Role.CASHIER)).isTrue();
        assertThat(service.isLocked(" Admin ", Role.CASHIER)).isTrue();
    }

    @Test
    void unknownUsernameLocksTheSameWay() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("unknown_user_123");
        }
        assertThat(service.isLocked("unknown_user_123", Role.CASHIER)).isTrue();
    }

    @Test
    void resetClearsAllLocks() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("user1");
        }
        assertThat(service.isLocked("user1", Role.CASHIER)).isTrue();

        service.reset();
        assertThat(service.isLocked("user1", Role.CASHIER)).isFalse();
    }

    @Test
    void floodStaysBounded() {
        LoginAttemptService bounded = new LoginAttemptService(clock, 5, 10, 100);
        for (int i = 0; i < 1000; i++) {
            bounded.loginFailed("user_" + i);
        }
        assertThat(bounded.trackedCount()).isLessThanOrEqualTo(100);
    }

    @Test
    void lockedAccountSurvivesFlood() {
        LoginAttemptService bounded = new LoginAttemptService(clock, 5, 10, 50);
        for (int i = 0; i < 5; i++) {
            bounded.loginFailed("victim");
        }
        assertThat(bounded.isLocked("victim", Role.CASHIER)).isTrue();

        for (int i = 0; i < 500; i++) {
            bounded.loginFailed("flooder_" + i);
        }
        assertThat(bounded.isLocked("victim", Role.CASHIER)).isTrue();
        assertThat(bounded.trackedCount()).isEqualTo(50);
    }

    @Test
    void oldestUnlockedEntryGoesFirst() {
        LoginAttemptService bounded = new LoginAttemptService(clock, 5, 10, 3);
        bounded.loginFailed("a");
        bounded.loginFailed("b");
        bounded.loginFailed("c");
        bounded.loginFailed("d");

        assertThat(bounded.trackedCount()).isEqualTo(3);

        for (int i = 0; i < 4; i++) {
            bounded.loginFailed("a");
        }
        assertThat(bounded.isLocked("a", Role.CASHIER)).isFalse();

        bounded.loginFailed("a");
        assertThat(bounded.isLocked("a", Role.CASHIER)).isTrue();
    }

    @Test
    void allLockedAtCap() {
        LoginAttemptService bounded = new LoginAttemptService(clock, 5, 10, 3);
        for (int i = 0; i < 5; i++) {
            bounded.loginFailed("u1");
        }
        clock.advance(Duration.ofMinutes(1));
        for (int i = 0; i < 5; i++) {
            bounded.loginFailed("u2");
        }
        clock.advance(Duration.ofMinutes(1));
        for (int i = 0; i < 5; i++) {
            bounded.loginFailed("u3");
        }
        assertThat(bounded.isLocked("u1", Role.CASHIER)).isTrue();
        assertThat(bounded.isLocked("u2", Role.CASHIER)).isTrue();
        assertThat(bounded.isLocked("u3", Role.CASHIER)).isTrue();

        bounded.loginFailed("u4");
        assertThat(bounded.trackedCount()).isEqualTo(3);
        assertThat(bounded.isLocked("u1", Role.CASHIER)).isFalse();
        assertThat(bounded.isLocked("u2", Role.CASHIER)).isTrue();
        assertThat(bounded.isLocked("u3", Role.CASHIER)).isTrue();
        assertThat(bounded.isLocked("u4", Role.CASHIER)).isFalse();

        for (int i = 0; i < 4; i++) {
            bounded.loginFailed("u4");
        }
        assertThat(bounded.isLocked("u4", Role.CASHIER)).isTrue();
        assertThat(bounded.isLocked("u2", Role.CASHIER)).isTrue();
        assertThat(bounded.isLocked("u3", Role.CASHIER)).isTrue();
    }

    @Test
    void lockLogging() {
        logbackLogger = (Logger) LoggerFactory.getLogger(LoginAttemptService.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        logbackLogger.addAppender(listAppender);

        for (int i = 0; i < 4; i++) {
            service.loginFailed("user1");
        }
        long warnCount = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .count();
        assertThat(warnCount).isZero();

        service.loginFailed("user1");
        List<ILoggingEvent> warnEvents = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .toList();
        assertThat(warnEvents).hasSize(1);
        assertThat(warnEvents.get(0).getFormattedMessage())
                .contains("user1")
                .containsIgnoringCase("lock");

        service.loginFailed("user1");
        warnEvents = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .toList();
        assertThat(warnEvents).hasSize(1);
    }

    @Test
    void logSanitising() {
        logbackLogger = (Logger) LoggerFactory.getLogger(LoginAttemptService.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        logbackLogger.addAppender(listAppender);

        String badName = "bad\nname x";
        for (int i = 0; i < 5; i++) {
            service.loginFailed(badName);
        }
        List<ILoggingEvent> warnEvents = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .toList();
        assertThat(warnEvents).hasSize(1);
        String message = warnEvents.get(0).getFormattedMessage();
        assertThat(message).doesNotContain("\n");
        assertThat(message).contains("user '");
        int start = message.indexOf("user '") + "user '".length();
        int end = message.indexOf("'", start);
        assertThat(end).isGreaterThan(start);
        String sanitizedName = message.substring(start, end);
        assertThat(sanitizedName).doesNotContain(" ").doesNotContain("\n");
    }

    @Test
    void constructorGuardThrowsOnInvalidArgs() {
        assertThrows(IllegalArgumentException.class, () ->
                new LoginAttemptService(clock, 0, 10));
        assertThrows(IllegalArgumentException.class, () ->
                new LoginAttemptService(clock, 5, 0));
        assertThrows(IllegalArgumentException.class, () ->
                new LoginAttemptService(clock, 5, 10, 0));
        assertThrows(IllegalArgumentException.class, () ->
                new LoginAttemptService(clock, 5, 10, 100, 0));
    }

    @Test
    void adminIsNeverHardLocked() {
        for (int i = 0; i < 50; i++) {
            service.loginFailed("admin");
            clock.advance(Duration.ofSeconds(300));
            assertThat(service.isLocked("admin", Role.ADMIN)).isFalse();
        }
    }

    @Test
    void adminThrottleRejectsWithinWindowAndAllowsAfter() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("admin");
        }
        assertThat(service.isLocked("admin", Role.ADMIN)).isTrue();

        clock.advance(Duration.ofSeconds(4));
        assertThat(service.isLocked("admin", Role.ADMIN)).isTrue();

        clock.advance(Duration.ofSeconds(1));
        assertThat(service.isLocked("admin", Role.ADMIN)).isFalse();

        service.loginSucceeded("admin");
        assertThat(service.isLocked("admin", Role.ADMIN)).isFalse();
    }

    @Test
    void evictionOrderEvictsSoonestLockEnd() {
        LoginAttemptService bounded = new LoginAttemptService(clock, 5, 10, 2);
        for (int i = 0; i < 5; i++) {
            bounded.loginFailed("older");
        }
        clock.advance(Duration.ofMinutes(2));
        for (int i = 0; i < 5; i++) {
            bounded.loginFailed("newer");
        }

        bounded.loginFailed("fresh");
        assertThat(bounded.trackedCount()).isEqualTo(2);
        assertThat(bounded.isLocked("older", Role.CASHIER)).isFalse();
        assertThat(bounded.isLocked("newer", Role.CASHIER)).isTrue();
    }

    @Test
    void firstSuccessAfterExpiryClearsCounter() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("cashier1");
        }
        assertThat(service.isLocked("cashier1", Role.CASHIER)).isTrue();

        clock.advance(Duration.ofMinutes(10));
        assertThat(service.isLocked("cashier1", Role.CASHIER)).isFalse();

        service.loginSucceeded("cashier1");
        service.loginFailed("cashier1");
        assertThat(service.isLocked("cashier1", Role.CASHIER)).isFalse();
    }

    @Test
    void highFailureCountWarnsOncePerMinute() {
        logbackLogger = (Logger) LoggerFactory.getLogger(LoginAttemptService.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        logbackLogger.addAppender(listAppender);

        for (int i = 0; i < 100; i++) {
            service.loginFailed("target");
        }
        long guessingWarnings = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .filter(e -> e.getFormattedMessage().contains("Possible guessing against user 'target'"))
                .count();
        assertThat(guessingWarnings).isZero();

        service.loginFailed("target");
        service.loginFailed("target");
        guessingWarnings = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .filter(e -> e.getFormattedMessage().contains("Possible guessing against user 'target'"))
                .count();
        assertThat(guessingWarnings).isEqualTo(1);

        clock.advance(Duration.ofMinutes(1));
        service.loginFailed("target");
        guessingWarnings = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .filter(e -> e.getFormattedMessage().contains("Possible guessing against user 'target'"))
                .count();
        assertThat(guessingWarnings).isEqualTo(2);
    }

    @Test
    void adminWaitDoublesAfterEachFailureAndResetsAfterWindow() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("admin");
        }
        Instant fifthFailureAt = clock.instant();

        int[] expectedWaits = {5, 10, 20, 40, 80, 160};
        for (int wait : expectedWaits) {
            clock.advance(Duration.ofSeconds(wait - 1));
            assertThat(service.isLocked("admin", Role.ADMIN)).isTrue();

            clock.advance(Duration.ofSeconds(1));
            assertThat(service.isLocked("admin", Role.ADMIN)).isFalse();

            service.loginFailed("admin");
        }

        clock.advance(Duration.between(clock.instant(), fifthFailureAt.plus(Duration.ofMinutes(10))));
        assertThat(service.isLocked("admin", Role.ADMIN)).isFalse();

        for (int i = 0; i < 4; i++) {
            service.loginFailed("admin");
            assertThat(service.isLocked("admin", Role.ADMIN)).isFalse();
        }
    }

    @Test
    void adminWaitIsCappedAt300Seconds() {
        LoginAttemptService longWindow = new LoginAttemptService(clock, 5, 120, 10000, 5);
        for (int i = 0; i < 5; i++) {
            longWindow.loginFailed("admin");
        }
        for (int failure = 6; failure <= 30; failure++) {
            long wait = Math.min(5L << Math.min((failure - 1) - 5, 10), 300);
            clock.advance(Duration.ofSeconds(wait));
            longWindow.loginFailed("admin");
        }

        clock.advance(Duration.ofSeconds(299));
        assertThat(longWindow.isLocked("admin", Role.ADMIN)).isTrue();

        clock.advance(Duration.ofSeconds(1));
        assertThat(longWindow.isLocked("admin", Role.ADMIN)).isFalse();
    }

    @Test
    void adminSuccessResetsGrowingWait() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("admin");
        }
        clock.advance(Duration.ofSeconds(5));
        service.loginFailed("admin");
        assertThat(service.isLocked("admin", Role.ADMIN)).isTrue();

        service.loginSucceeded("admin");
        for (int i = 0; i < 4; i++) {
            service.loginFailed("admin");
            assertThat(service.isLocked("admin", Role.ADMIN)).isFalse();
        }
    }

    @Test
    void cashierLockoutIsUnchanged() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("cashier1");
        }
        assertThat(service.isLocked("cashier1", Role.CASHIER)).isTrue();

        clock.advance(Duration.ofMinutes(9).plusSeconds(59));
        assertThat(service.isLocked("cashier1", Role.CASHIER)).isTrue();

        clock.advance(Duration.ofSeconds(1));
        assertThat(service.isLocked("cashier1", Role.CASHIER)).isFalse();
    }

    @Test
    void untrustedFailuresLockUntrustedSideOnlyForCashierAndAdmin() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("cashier1", false);
            service.loginFailed("admin1", false);
        }
        assertThat(service.isLocked("cashier1", Role.CASHIER, false)).isTrue();
        assertThat(service.isLocked("cashier1", Role.CASHIER, true)).isFalse();
        assertThat(service.isLocked("admin1", Role.ADMIN, false)).isTrue();
        assertThat(service.isLocked("admin1", Role.ADMIN, true)).isFalse();
    }

    @Test
    void trustedFailuresLockTrustedSideOnly() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("cashier1", true);
            service.loginFailed("admin1", true);
        }
        assertThat(service.isLocked("cashier1", Role.CASHIER, true)).isTrue();
        assertThat(service.isLocked("cashier1", Role.CASHIER, false)).isFalse();
        assertThat(service.isLocked("admin1", Role.ADMIN, true)).isTrue();
        assertThat(service.isLocked("admin1", Role.ADMIN, false)).isFalse();
    }

    @Test
    void loginSucceededWithoutTrustedFlagClearsBothCounters() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("user1", true);
            service.loginFailed("user1", false);
        }
        assertThat(service.isLocked("user1", Role.CASHIER, true)).isTrue();
        assertThat(service.isLocked("user1", Role.CASHIER, false)).isTrue();

        service.loginSucceeded("user1");

        assertThat(service.isLocked("user1", Role.CASHIER, true)).isFalse();
        assertThat(service.isLocked("user1", Role.CASHIER, false)).isFalse();
    }

    @Test
    void loginSucceededTrustedLeavesUntrustedCounter() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("user1", true);
            service.loginFailed("user1", false);
        }

        service.loginSucceeded("user1", true);

        assertThat(service.isLocked("user1", Role.CASHIER, true)).isFalse();
        assertThat(service.isLocked("user1", Role.CASHIER, false)).isTrue();
    }

    @Test
    void prefixedUsernamesCannotReachPlainUsernameCounters() {
        for (int i = 0; i < 5; i++) {
            service.loginFailed("T:admin", false);
            service.loginFailed("U:admin", true);
        }
        assertThat(service.isLocked("admin", Role.ADMIN, true)).isFalse();
        assertThat(service.isLocked("admin", Role.ADMIN, false)).isFalse();
    }

    @Test
    void limitReachedLogLineShowsPlainUsernameWithoutPrefix() {
        logbackLogger = (Logger) LoggerFactory.getLogger(LoginAttemptService.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        logbackLogger.addAppender(listAppender);

        for (int i = 0; i < 5; i++) {
            service.loginFailed("plainuser", true);
        }

        List<ILoggingEvent> warnEvents = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .toList();
        assertThat(warnEvents).hasSize(1);
        assertThat(warnEvents.get(0).getFormattedMessage())
                .contains("user 'plainuser'")
                .doesNotContain("T:plainuser")
                .doesNotContain("U:plainuser");
    }

    private static class MutableClock extends Clock {
        private Instant now;
        private final ZoneId zone;

        MutableClock(Instant start, ZoneId zone) {
            this.now = start;
            this.zone = zone;
        }

        void advance(Duration duration) {
            this.now = this.now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
