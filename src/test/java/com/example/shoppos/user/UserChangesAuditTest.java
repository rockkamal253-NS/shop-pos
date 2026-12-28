package com.example.shoppos.user;

import com.example.shoppos.audit.AuditService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

/** A user change and its audit row are saved together: when the row cannot be written, nothing changes. */
@SpringBootTest
@ActiveProfiles("test")
@WithMockUser(roles = "ADMIN")
class UserChangesAuditTest {

    private static final String PASSWORD = "Osprey-1187-dd";

    @Autowired
    private UserAdminService admin;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private AuditService audit;

    private final String name = "ua_" + UUID.randomUUID().toString().substring(0, 8);
    private User cashier;

    @BeforeEach
    void setUp() {
        cashier = users.save(new User(name, "old-hash", "Audit Cashier", Role.CASHIER));
        doThrow(new IllegalStateException("audit table full")).when(audit).record(any(), any(), any(), any(), any());
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from users where username like ?", name + "%");
    }

    @Test
    void createUserIsUndone() {
        assertThatThrownBy(() -> admin.createUser(name + "_new", "New", PASSWORD, Role.ADMIN))
                .hasMessage("audit table full");

        assertThat(users.existsByUsername(name + "_new")).isFalse();
    }

    @Test
    void passwordResetIsUndone() {
        assertThatThrownBy(() -> admin.resetPassword(null, cashier.getId(), PASSWORD)).hasMessage("audit table full");

        assertThat(users.findById(cashier.getId()).orElseThrow().getPassword()).isEqualTo("old-hash");
    }

    @Test
    void disableIsUndone() {
        assertThatThrownBy(() -> admin.setEnabled(null, cashier.getId(), false)).hasMessage("audit table full");

        assertThat(users.findById(cashier.getId()).orElseThrow().isEnabled()).isTrue();
    }
}
