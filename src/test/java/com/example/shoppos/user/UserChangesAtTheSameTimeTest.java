package com.example.shoppos.user;

import com.example.shoppos.AsAdmin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindingResult;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Two people change the same user at the same moment: neither change may undo the other. */
@SpringBootTest
@ActiveProfiles("test")
class UserChangesAtTheSameTimeTest {

    private static final String OLD = "Heron-4417-aa";
    private static final String OWN_NEW = "Falcon-5528-bb";
    private static final String ADMIN_NEW = "Osprey-6639-cc";

    @Autowired
    private AccountService account;

    @Autowired
    private UserAdminService admin;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    private User cashier;

    @BeforeEach
    void createCashier() {
        cashier = users.save(new User("same_time_cashier", passwordEncoder.encode(OLD), "Same Time", Role.CASHIER));
    }

    @AfterEach
    void removeCashier() {
        jdbc.update("delete from users where username = 'same_time_cashier'");
    }

    @Test
    void ownPasswordChangeDoesNotEnableADisabledUserAgain() throws Exception {
        BindingResult result = secondWhileFirstIsNotCommitted(this::disable, this::changeOwnPassword);

        assertRefused(result);
        assertThat(saved().isEnabled()).isFalse();
        assertPasswordIs(OLD);
    }

    @Test
    void ownPasswordChangeDoesNotReplaceThePasswordSetByAnAdmin() throws Exception {
        BindingResult result = secondWhileFirstIsNotCommitted(this::resetPassword, this::changeOwnPassword);

        assertRefused(result);
        assertPasswordIs(ADMIN_NEW);
    }

    @Test
    void secondOwnPasswordChangeWithTheSameOldPasswordIsRefused() throws Exception {
        User secondBrowser = users.findById(cashier.getId()).orElseThrow();
        BindingResult result = secondWhileFirstIsNotCommitted(
                () -> changeOwnPassword(cashier, ADMIN_NEW), () -> changeOwnPassword(secondBrowser, OWN_NEW));

        assertRefused(result);
        assertPasswordIs(ADMIN_NEW);
    }

    @Test
    void disablingKeepsTheNewPassword() throws Exception {
        secondWhileFirstIsNotCommitted(this::changeOwnPassword, this::disable);

        assertThat(saved().isEnabled()).isFalse();
        assertPasswordIs(OWN_NEW);
    }

    @Test
    void resettingThePasswordDoesNotEnableADisabledUserAgain() throws Exception {
        secondWhileFirstIsNotCommitted(this::disable, this::resetPassword);

        assertThat(saved().isEnabled()).isFalse();
        assertPasswordIs(ADMIN_NEW);
    }

    @Test
    void ownPasswordChangeGivesTheCallerTheSavedPassword() {
        // The controller needs it to keep this browser signed in.
        assertThat(changeOwnPassword().hasErrors()).isFalse();

        assertThat(cashier.getPassword()).isEqualTo(saved().getPassword());
        assertPasswordIs(OWN_NEW);
    }

    /** Starts {@code second} in another thread before {@code first} is committed, and returns its result. */
    private <T> T secondWhileFirstIsNotCommitted(Callable<?> first, Callable<T> second) throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<T> waiting = new TransactionTemplate(transactions).execute(tx -> {
                try {
                    first.call();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                users.flush();
                Future<T> f = pool.submit(second);
                assertThatThrownBy(() -> f.get(800, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                return f;
            });
            return waiting.get(20, TimeUnit.SECONDS);
        }
    }

    private BindingResult changeOwnPassword() {
        return changeOwnPassword(cashier, OWN_NEW);
    }

    private BindingResult changeOwnPassword(User user, String newPassword) {
        PasswordChangeForm form = new PasswordChangeForm(OLD, newPassword, newPassword);
        BindingResult binding = new BeanPropertyBindingResult(form, "form");
        boolean changed = account.changePassword(user, form, binding);
        assertThat(changed).isEqualTo(!binding.hasErrors());
        return binding;
    }

    private Void disable() {
        AsAdmin.run(() -> admin.setEnabled(null, cashier.getId(), false));
        return null;
    }

    private Void resetPassword() {
        AsAdmin.run(() -> admin.resetPassword(null, cashier.getId(), ADMIN_NEW));
        return null;
    }

    private User saved() {
        return users.findById(cashier.getId()).orElseThrow();
    }

    private void assertPasswordIs(String expected) {
        assertThat(passwordEncoder.matches(expected, saved().getPassword())).as("password is " + expected).isTrue();
    }

    private static void assertRefused(BindingResult result) {
        assertThat(result.getFieldErrors("currentPassword"))
                .extracting(e -> e.getDefaultMessage())
                .containsExactly("Your account was changed in the meantime. Sign in again.");
    }
}
