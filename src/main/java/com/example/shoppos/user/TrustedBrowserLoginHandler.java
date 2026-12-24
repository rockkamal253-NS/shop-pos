package com.example.shoppos.user;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;

/**
 * Issues the per-user trusted-browser cookie after a successful form login,
 * then continues with the standard saved-request redirect (default "/").
 */
@Component
public class TrustedBrowserLoginHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    private static final Duration COOKIE_MAX_AGE = Duration.ofDays(180);

    private final boolean secureCookie;

    public TrustedBrowserLoginHandler(@Value("${server.servlet.session.cookie.secure:false}") boolean secureCookie) {
        this.secureCookie = secureCookie;
        setDefaultTargetUrl("/");
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        if (authentication != null && authentication.getPrincipal() instanceof UserPrincipal principal) {
            Long userId = principal.getId();
            String passwordHash = principal.getPassword();
            if (userId != null && passwordHash != null && !passwordHash.isEmpty()) {
                ResponseCookie cookie = ResponseCookie.from(
                                TrustedBrowser.cookieName(userId),
                                TrustedBrowser.token(userId, passwordHash))
                        .httpOnly(true)
                        .secure(secureCookie)
                        .sameSite("Lax")
                        .path("/")
                        .maxAge(COOKIE_MAX_AGE)
                        .build();
                response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
            }
        }
        super.onAuthenticationSuccess(request, response, authentication);
    }
}
