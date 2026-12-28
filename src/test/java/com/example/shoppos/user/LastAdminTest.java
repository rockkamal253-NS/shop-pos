package com.example.shoppos.user;

import com.example.shoppos.AsAdmin;
import com.example.shoppos.common.web.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Two admins who disable each other at the same moment must not leave the shop without an admin. */
@SpringBootTest
@ActiveProfiles("test")
class LastAdminTest {

    @Autowired
    private UserAdminService service;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    private List<Long> otherAdmins;
    private User a;
    private User b;

    @BeforeEach
    void onlyTwoAdmins() {
        otherAdmins = jdbc.queryForList("select id from users where role = 'ADMIN' and enabled = true", Long.class);
        otherAdmins.forEach(id -> jdbc.update("update users set enabled = false where id = ?", id));
        a = users.save(new User("last_admin_a", "hash", "Admin A", Role.ADMIN));
        b = users.save(new User("last_admin_b", "hash", "Admin B", Role.ADMIN));
    }

    @AfterEach
    void restore() {
        jdbc.update("delete from users where username like 'last_admin_%'");
        otherAdmins.forEach(id -> jdbc.update("update users set enabled = true where id = ?", id));
    }

    @Test
    void secondChangeWaitsForTheFirstAndIsRefused() throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> second = new TransactionTemplate(transactions).execute(tx -> {
                AsAdmin.run(() -> service.setEnabled(a.getId(), b.getId(), false));
                users.flush();
                Future<?> f = pool.submit(() -> AsAdmin.run(() -> service.setEnabled(b.getId(), a.getId(), false)));
                // The first change is not committed yet, so the second one has to wait.
                assertThatThrownBy(() -> f.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                return f;
            });

            assertThatThrownBy(() -> second.get(20, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause().isInstanceOf(BusinessRuleException.class)
                    .hasMessage("At least one enabled admin is required.");
        }
        assertThat(users.findById(a.getId()).orElseThrow().isEnabled()).isTrue();
        assertThat(users.findById(b.getId()).orElseThrow().isEnabled()).isFalse();
    }
}
