package com.example.shoppos.user;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditService;
import com.example.shoppos.common.web.BusinessRuleException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.BindingResult;

@Service
public class AccountService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptService loginAttemptService;
    private final AuditService auditService;

    public AccountService(UserRepository users,
                          PasswordEncoder passwordEncoder,
                          LoginAttemptService loginAttemptService,
                          AuditService auditService) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.loginAttemptService = loginAttemptService;
        this.auditService = auditService;
    }

    /** On success {@code user} gets the new hash too, because the caller keeps this browser signed in with it. */
    @Transactional
    public boolean changePassword(User user, PasswordChangeForm form, BindingResult binding) {
        boolean trusted = TrustedBrowser.check(user.getId(), user.getPassword());
        if (loginAttemptService.isLocked(user.getUsername(), user.getRole(), trusted)) {
            binding.rejectValue("currentPassword", "account.locked", "Account is temporarily locked. Try again later.");
            return false;
        }

        String currentPassword = form.getCurrentPassword() != null ? form.getCurrentPassword() : "";
        String newPassword = form.getNewPassword() != null ? form.getNewPassword() : "";
        String confirmPassword = form.getConfirmPassword() != null ? form.getConfirmPassword() : "";

        if (!passwordEncoder.matches(currentPassword, user.getPassword())) {
            boolean limitReached = loginAttemptService.loginFailed(user.getUsername(), trusted);
            auditService.recordLogin(AuditAction.LOGIN_FAILED, user.getUsername());
            if (limitReached) {
                auditService.recordLogin(AuditAction.LOGIN_LIMIT_REACHED, user.getUsername());
            }
            binding.rejectValue("currentPassword", "currentPassword.incorrect", "Current password is incorrect.");
        }

        if (newPassword.length() < 8 || newPassword.length() > 72) {
            if (!binding.hasFieldErrors("newPassword")) {
                binding.rejectValue("newPassword", "newPassword.length", "New password must be between 8 and 72 characters.");
            }
        } else {
            try {
                PasswordPolicy.validate(newPassword, user.getUsername(), user.getRole());
                if (passwordEncoder.matches(newPassword, user.getPassword())) {
                    binding.rejectValue("newPassword", "newPassword.sameAsCurrent", "New password must differ from current password.");
                }
            } catch (BusinessRuleException e) {
                binding.rejectValue("newPassword", "newPassword.policy", e.getMessage());
            }
        }

        if (!newPassword.equals(confirmPassword)) {
            if (!binding.hasFieldErrors("confirmPassword")) {
                binding.rejectValue("confirmPassword", "confirmPassword.mismatch", "New passwords do not match.");
            }
        }

        if (binding.hasErrors()) {
            return false;
        }

        String newHash = passwordEncoder.encode(newPassword);
        // Checking and encoding passwords is slow, so the lock starts only here.
        User saved = users.findByIdForUpdate(user.getId()).orElse(null);
        if (saved == null || !saved.isEnabled() || !saved.getPassword().equals(user.getPassword())) {
            binding.rejectValue("currentPassword", "account.changed", "Your account was changed in the meantime. Sign in again.");
            return false;
        }
        saved.setPasswordHash(newHash);
        users.save(saved);
        user.setPasswordHash(newHash);
        loginAttemptService.loginSucceeded(user.getUsername());
        auditService.record(AuditAction.PASSWORD_CHANGED, "USER", user.getId(), user.getUsername(), null);
        return true;
    }
}
