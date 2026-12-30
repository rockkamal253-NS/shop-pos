package com.example.shoppos.audit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The database itself refuses to change the audit log and the stock history (PostgreSQL only, migration V9). */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED) // a refused statement would end the test's transaction
class HistoryLockPostgresTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AuditRepository audit;
    @Autowired
    private PlatformTransactionManager transactions;

    private final Clock clock = Clock.system(ZoneId.of("Africa/Cairo"));

    @BeforeEach
    void setUp() {
        if (count("stock_movements") == 0) {
            jdbc.update("insert into users (username, password_hash, display_name, role, enabled) values ('lock', 'h', 'Lock', 'ADMIN', true) on conflict do nothing");
            jdbc.update("insert into categories (name) values ('Lock') on conflict do nothing");
            jdbc.update("""
                    insert into products (name, sku, barcode, category_id, cost_price, sell_price, stock_quantity, low_stock_threshold, active)
                    select 'Lock tea', 'LOCK-1', 'LOCK-1', id, 1, 2, 5, 1, true from categories on conflict do nothing""");
            jdbc.update("""
                    insert into stock_movements (product_id, movement_type, quantity_delta, stock_after, reference, user_id, note)
                    select p.id, 'RECEIVE', 5, 5, 'INITIAL', u.id, 'n' from products p, users u""");
        }
        save("today", AuditAction.SALE_VOIDED, LocalDateTime.now(clock));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "update audit_log set details = 'changed'",
            "delete from audit_log",
            "truncate audit_log",
            "update stock_movements set quantity_delta = 1",
            "delete from stock_movements",
            "truncate stock_movements",
            "truncate products cascade"})
    void historyCannotBeChanged(String sql) {
        long auditRows = count("audit_log");

        assertThatThrownBy(() -> jdbc.execute(sql)).hasMessageContaining("history cannot be changed");

        assertThat(count("audit_log")).isEqualTo(auditRows);
        assertThat(count("stock_movements")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select quantity_delta from stock_movements", Integer.class)).isEqualTo(5);
    }

    @Test
    void nightlyCleanupStillWorks_alsoWhenItIsSetToFewerDays() {
        LocalDateTime now = LocalDateTime.now(clock);
        save("old", AuditAction.LOGIN_SUCCESS, now.minusDays(90).minusMinutes(1));
        save("old", AuditAction.CART_CLEARED, now.minusDays(365).minusMinutes(1));
        save("kept", AuditAction.LOGIN_FAILED, now.minusDays(80));
        save("kept", AuditAction.CART_CLEARED, now.minusDays(300));
        save("kept", AuditAction.SALE_DISCOUNTED, now.minusDays(3000));

        Integer deleted = new TransactionTemplate(transactions)
                .execute(s -> new AuditPurgeJob(audit, clock, 10, 10).purgeExpired());

        assertThat(deleted).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where actor_username = 'old'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where actor_username = 'kept'", Long.class)).isEqualTo(3);
        assertThatThrownBy(() -> jdbc.update("delete from audit_log where actor_username = 'kept' and action = 'LOGIN_FAILED'"))
                .hasMessageContaining("history cannot be changed");
        assertThatThrownBy(() -> jdbc.update("delete from audit_log where actor_username = 'kept' and action = 'CART_CLEARED'"))
                .hasMessageContaining("history cannot be changed");
        assertThatThrownBy(() -> jdbc.update("delete from audit_log where actor_username = 'kept' and action = 'SALE_DISCOUNTED'"))
                .hasMessageContaining("history cannot be changed");
    }

    private void save(String user, AuditAction action, LocalDateTime when) {
        audit.saveAndFlush(new AuditEntry(when, user, null, action, null, null, null, null));
    }

    private long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }
}
