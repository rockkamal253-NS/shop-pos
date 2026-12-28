package com.example.shoppos.user;

import com.example.shoppos.common.web.LoginPage;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Signs a user out when the account was disabled or its password or role changed since the login.
 * The in-memory session registry cannot do that for sessions that were restored after a restart.
 */
public class ActiveUserFilter extends OncePerRequestFilter {

    /** These need no user, so they cost no database query. */
    private static final RequestMatcher PUBLIC_FILES = new OrRequestMatcher(
            path("/css/**"), path("/js/**"), path("/vendor/**"), path("/fonts/**"),
            path("/favicon*.svg"));

    private final CurrentUserService currentUser;

    public ActiveUserFilter(CurrentUserService currentUser) {
        this.currentUser = currentUser;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return PUBLIC_FILES.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof UserPrincipal principal
                && !currentUser.isStillValid(principal)) {
            new SecurityContextLogoutHandler().logout(request, response, authentication);
            LoginPage.open(request, response);
            return;
        }
        chain.doFilter(request, response);
    }

    private static RequestMatcher path(String pattern) {
        return PathPatternRequestMatcher.withDefaults().matcher(pattern);
    }
}
