package com.example.shoppos.user;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditService;
import com.example.shoppos.common.web.BusinessRuleException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;

/** Turning the login code on and off. Only for admins: they can see and change everything. */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class LoginCodeService {

    static final int BACKUP_CODES = 10;
    static final int BACKUP_CODE_LENGTH = 10;
    private static final int FEW_BACKUP_CODES = 3;

    private final LoginCodeRepository codes;
    private final LoginBackupCodeRepository backupCodes;
    private final LoginCodeKey key;
    private final LoginCodeAttempts attempts;
    private final UserRepository users;
    private final AuditService auditService;
    private final Clock clock;

    LoginCodeService(LoginCodeRepository codes, LoginBackupCodeRepository backupCodes, LoginCodeKey key,
                     LoginCodeAttempts attempts, UserRepository users, AuditService auditService, Clock clock) {
        this.codes = codes;
        this.backupCodes = backupCodes;
        this.key = key;
        this.attempts = attempts;
        this.users = users;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** @param available false when the server has no key for the codes */
    public record Status(boolean available, boolean on, long backupCodesLeft) {

        public boolean fewBackupCodes() {
            return on && backupCodesLeft <= FEW_BACKUP_CODES;
        }
    }

    @Transactional(readOnly = true)
    public Status status(Long userId) {
        boolean on = codes.existsById(userId);
        return new Status(key.isSet(), on, on ? backupCodes.countByUserId(userId) : 0);
    }

    @Transactional(readOnly = true)
    public Set<Long> usersWithCode() {
        return codes.findUserIds();
    }

    /** A new secret, encrypted. It is not saved before the user has typed a right code from the phone. */
    public String newSecret(Long userId) {
        if (!key.isSet()) {
            throw new BusinessRuleException("Login codes are not set up on this server yet.");
        }
        return key.encrypt(userId, Totp.newSecret());
    }

    public String readSecret(Long userId, String encryptedSecret) {
        return key.decrypt(userId, encryptedSecret);
    }

    /** Returns the backup codes. They are shown once, because only their hashes are saved. Empty = wrong code. */
    @Transactional
    public List<String> turnOn(Long userId, String encryptedSecret, String typed) {
        OptionalLong step = Totp.matchingStep(key.decrypt(userId, encryptedSecret), LoginCodeCheck.normalize(typed), clock.instant());
        if (step.isEmpty()) {
            return List.of();
        }
        User user = lock(userId);
        if (codes.existsById(userId)) {
            throw new BusinessRuleException("The login code is already on.");
        }
        codes.save(new LoginCode(userId, encryptedSecret, step.getAsLong(), LocalDateTime.now(clock)));
        List<String> fresh = newBackupCodes(userId);
        attempts.clear(userId);
        auditService.record(AuditAction.LOGIN_CODE_ON, "USER", userId, user.getUsername(), null);
        return fresh;
    }

    /** The old backup codes stop working. Check the user's code first, see {@link LoginCodeCheck}. */
    @Transactional
    public List<String> renewBackupCodes(Long userId) {
        User user = lock(userId);
        if (!codes.existsById(userId)) {
            throw new BusinessRuleException("The login code is off.");
        }
        List<String> fresh = newBackupCodes(userId);
        auditService.record(AuditAction.LOGIN_BACKUP_CODES_RENEWED, "USER", userId, user.getUsername(), null);
        return fresh;
    }

    /** For the own account. Check the user's code first, see {@link LoginCodeCheck}. */
    @Transactional
    public void turnOff(Long userId) {
        turnOff(lock(userId));
    }

    /** For another admin whose phone and backup codes are lost. */
    @Transactional
    public void turnOffFor(Long actingUserId, Long targetUserId) {
        if (targetUserId == null || targetUserId.equals(actingUserId)) {
            throw new BusinessRuleException("Turn off your own login code on its own page.");
        }
        turnOff(lock(targetUserId));
    }

    private void turnOff(User user) {
        backupCodes.deleteByUser(user.getId());
        if (codes.deleteByUser(user.getId()) == 0) {
            throw new BusinessRuleException("The login code is already off.");
        }
        attempts.clear(user.getId());
        auditService.record(AuditAction.LOGIN_CODE_OFF, "USER", user.getId(), user.getUsername(), null);
    }

    private List<String> newBackupCodes(Long userId) {
        backupCodes.deleteByUser(userId);
        List<String> fresh = new ArrayList<>();
        for (int i = 0; i < BACKUP_CODES; i++) {
            String code = Totp.randomText(BACKUP_CODE_LENGTH);
            backupCodes.save(new LoginBackupCode(userId, key.hash(userId, code)));
            fresh.add(code.substring(0, BACKUP_CODE_LENGTH / 2) + "-" + code.substring(BACKUP_CODE_LENGTH / 2));
        }
        return fresh;
    }

    /** Two changes of the same login code run one after the other. */
    private User lock(Long userId) {
        return users.findByIdForUpdate(userId).orElseThrow(() -> new BusinessRuleException("User not found."));
    }
}
