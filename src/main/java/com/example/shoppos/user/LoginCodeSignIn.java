package com.example.shoppos.user;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.AbstractAuthenticationProcessingFilter;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.Serial;
import java.time.Clock;

/**
 * The second step of the sign-in. For a user with a login code, a right password ends in
 * {@link CodeNeededException}: Spring Security sees a failed login, so nobody is signed in and nothing is open.
 * Only the right code on /login/code signs the user in, with the same steps as a normal login.
 */
@Component
public class LoginCodeSignIn {

    private final UserDetailsService userDetails;
    private final PasswordEncoder passwordEncoder;
    private final LoginCodeCheck codes;
    private final AuthenticationEventPublisher events;
    private final TrustedBrowserLoginHandler successHandler;
    private final Clock clock;

    LoginCodeSignIn(UserDetailsService userDetails, PasswordEncoder passwordEncoder, LoginCodeCheck codes,
                    AuthenticationEventPublisher events, TrustedBrowserLoginHandler successHandler, Clock clock) {
        this.userDetails = userDetails;
        this.passwordEncoder = passwordEncoder;
        this.codes = codes;
        this.events = events;
        this.successHandler = successHandler;
        this.clock = clock;
    }

    public AuthenticationManager authenticationManager() {
        DaoAuthenticationProvider password = new DaoAuthenticationProvider(userDetails);
        password.setPasswordEncoder(passwordEncoder);
        // Runs only after the password was right.
        password.setPostAuthenticationChecks(user -> {
            UserPrincipal principal = (UserPrincipal) user;
            if (codes.isOn(principal.getId())) {
                throw new CodeNeededException(principal);
            }
        });
        ProviderManager manager = new ProviderManager(password, new CodeProvider());
        manager.setAuthenticationEventPublisher(events);
        return manager;
    }

    /** For the password form. */
    public AuthenticationFailureHandler passwordFailureHandler() {
        AuthenticationFailureHandler wrongPassword = new SimpleUrlAuthenticationFailureHandler("/login?error");
        return (request, response, e) -> {
            if (e instanceof CodeNeededException needed) {
                PendingLogin.start(request, needed.user, clock.instant());
                response.sendRedirect(request.getContextPath() + "/login/code");
            } else {
                wrongPassword.onAuthenticationFailure(request, response, e);
            }
        };
    }

    /** Adds the filter that receives the code. */
    public AbstractHttpConfigurer<?, HttpSecurity> codeForm() {
        return new CodeForm();
    }

    /** Not static: it needs the parts above. */
    private final class CodeForm extends AbstractHttpConfigurer<CodeForm, HttpSecurity> {
        @Override
        public void configure(HttpSecurity http) {
            CodeFilter filter = new CodeFilter(http.getSharedObject(AuthenticationManager.class), clock);
            filter.setSessionAuthenticationStrategy(http.getSharedObject(SessionAuthenticationStrategy.class));
            filter.setSecurityContextRepository(http.getSharedObject(SecurityContextRepository.class));
            filter.setAuthenticationSuccessHandler(successHandler);
            filter.setAuthenticationFailureHandler((request, response, e) -> {
                String next;
                if (e instanceof WrongCodeException) {
                    next = "/login/code?error";
                } else if (e instanceof LockedException) {
                    next = "/login/code?wait";
                } else {
                    PendingLogin.end(request);
                    next = "/login?expired";
                }
                response.sendRedirect(request.getContextPath() + next);
            });
            http.addFilterAfter(filter, UsernamePasswordAuthenticationFilter.class);
        }
    }

    private static final class CodeFilter extends AbstractAuthenticationProcessingFilter {

        private final Clock clock;

        CodeFilter(AuthenticationManager manager, Clock clock) {
            super(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/login/code"), manager);
            this.clock = clock;
        }

        @Override
        public Authentication attemptAuthentication(HttpServletRequest request, HttpServletResponse response) {
            PendingLogin pending = PendingLogin.find(request, clock.instant());
            if (pending == null) {
                throw new LoginExpiredException();
            }
            return getAuthenticationManager().authenticate(new CodeToken(pending, request.getParameter("code")));
        }

        @Override
        protected void successfulAuthentication(HttpServletRequest request, HttpServletResponse response, FilterChain chain,
                                                Authentication result) throws IOException, ServletException {
            PendingLogin.end(request);
            super.successfulAuthentication(request, response, chain, result);
        }
    }

    private final class CodeProvider implements AuthenticationProvider {

        @Override
        public Authentication authenticate(Authentication authentication) {
            CodeToken token = (CodeToken) authentication;
            // Read again: in the meantime the account can be disabled, or get another password.
            if (!(userDetails.loadUserByUsername(token.pending.username()) instanceof UserPrincipal user) || !user.isEnabled()
                    || !token.pending.passwordHash().equals(user.getPassword()) || !codes.isOn(user.getId())) {
                throw new LoginExpiredException();
            }
            return switch (codes.check(user, token.code)) {
                case RIGHT -> UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities());
                case WRONG -> throw new WrongCodeException();
                case WAIT -> throw new LockedException("Too many wrong login codes");
            };
        }

        @Override
        public boolean supports(Class<?> type) {
            return CodeToken.class.isAssignableFrom(type);
        }
    }

    private static final class CodeToken extends AbstractAuthenticationToken {

        @Serial
        private static final long serialVersionUID = 1L;
        private final PendingLogin pending;
        private final String code;

        CodeToken(PendingLogin pending, String code) {
            super(AuthorityUtils.NO_AUTHORITIES);
            this.pending = pending;
            this.code = code;
        }

        @Override
        public Object getCredentials() {
            return code;
        }

        @Override
        public Object getPrincipal() {
            return pending.username();
        }
    }

    private static final class CodeNeededException extends AuthenticationException {

        private final transient UserPrincipal user;

        CodeNeededException(UserPrincipal user) {
            super("A login code is needed too");
            this.user = user;
        }
    }

    private static final class WrongCodeException extends AuthenticationException {
        WrongCodeException() {
            super("Wrong login code");
        }
    }

    private static final class LoginExpiredException extends AuthenticationException {
        LoginExpiredException() {
            super("The password step is too old");
        }
    }
}
