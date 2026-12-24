package com.example.shoppos.user;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditService;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.stereotype.Component;

@Component
public class AuthenticationEventListener {

    private final LoginAttemptService loginAttemptService;
    private final AuditService auditService;

    public AuthenticationEventListener(LoginAttemptService loginAttemptService, AuditService auditService) {
        this.loginAttemptService = loginAttemptService;
        this.auditService = auditService;
    }

    @EventListener
    public void onBadCredentials(AuthenticationFailureBadCredentialsEvent event) {
        if (event.getAuthentication() != null && event.getAuthentication().getName() != null) {
            String username = event.getAuthentication().getName();
            boolean limitReached = loginAttemptService.loginFailed(username, TrustedBrowser.currentAttemptTrusted());
            auditService.recordLogin(AuditAction.LOGIN_FAILED, username);
            if (limitReached) {
                auditService.recordLogin(AuditAction.LOGIN_LIMIT_REACHED, username);
            }
        }
    }

    @EventListener
    public void onAuthenticationSuccess(AuthenticationSuccessEvent event) {
        if (event.getAuthentication() != null && event.getAuthentication().getName() != null) {
            String username = event.getAuthentication().getName();
            loginAttemptService.loginSucceeded(username, TrustedBrowser.currentAttemptTrusted());
            auditService.recordLogin(AuditAction.LOGIN_SUCCESS, username);
        }
    }
}
