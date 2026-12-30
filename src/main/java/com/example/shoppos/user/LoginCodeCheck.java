package com.example.shoppos.user;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Locale;
import java.util.OptionalLong;

/** Decides whether a typed code is right. Used at the sign-in and before a change of the login code itself. */
@Component
public class LoginCodeCheck {

    public enum Result { RIGHT, WRONG, WAIT }

    private static final Logger log = LoggerFactory.getLogger(LoginCodeCheck.class);

    private final LoginCodeRepository codes;
    private final LoginBackupCodeRepository backupCodes;
    private final LoginCodeKey key;
    private final LoginCodeAttempts attempts;
    private final AuditService auditService;
    private final Clock clock;

    LoginCodeCheck(LoginCodeRepository codes, LoginBackupCodeRepository backupCodes, LoginCodeKey key,
                   LoginCodeAttempts attempts, AuditService auditService, Clock clock) {
        this.codes = codes;
        this.backupCodes = backupCodes;
        this.key = key;
        this.attempts = attempts;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public boolean isOn(Long userId) {
        return codes.existsById(userId);
    }

    @Transactional
    public Result check(UserPrincipal user, String typed) {
        boolean trusted = TrustedBrowser.check(user.getId(), user.getPassword());
        if (!attempts.start(user.getId(), trusted)) {
            return Result.WAIT;
        }
        if (isRight(user, normalize(typed))) {
            attempts.succeeded(user.getId(), trusted);
            return Result.RIGHT;
        }
        auditService.recordLogin(AuditAction.LOGIN_CODE_FAILED, user.getUsername());
        if (attempts.mustWait(user.getId(), trusted)) {
            auditService.recordLogin(AuditAction.LOGIN_LIMIT_REACHED, user.getUsername());
        }
        return Result.WRONG;
    }

    private boolean isRight(UserPrincipal user, String code) {
        try {
            return code.matches("[0-9]{6}") ? isRightPhoneCode(user.getId(), code) : isRightBackupCode(user, code);
        } catch (IllegalStateException | IllegalArgumentException e) {
            log.error("The login code of user id {} cannot be checked: {}", user.getId(), e.getMessage());
            return false;
        }
    }

    private boolean isRightPhoneCode(Long userId, String code) {
        LoginCode saved = codes.findById(userId).orElse(null);
        if (saved == null) {
            return false;
        }
        OptionalLong step = Totp.matchingStep(key.decrypt(userId, saved.getSecret()), code, clock.instant());
        return step.isPresent() && codes.useStep(userId, step.getAsLong()) == 1;
    }

    private boolean isRightBackupCode(UserPrincipal user, String code) {
        if (code.length() != LoginCodeService.BACKUP_CODE_LENGTH
                || backupCodes.useCode(user.getId(), key.hash(user.getId(), code)) != 1) {
            return false;
        }
        auditService.recordFor(user, AuditAction.LOGIN_BACKUP_CODE_USED, "left=" + backupCodes.countByUserId(user.getId()));
        return true;
    }

    static String normalize(String typed) {
        return typed == null ? "" : typed.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }
}
