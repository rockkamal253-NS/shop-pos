package com.example.shoppos.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import com.example.shoppos.common.web.LoginPage;
import com.example.shoppos.user.ActiveUserFilter;
import com.example.shoppos.user.CurrentUserService;
import com.example.shoppos.user.LoginCodeSignIn;
import com.example.shoppos.user.TrustedBrowserLoginHandler;
import java.time.Clock;
import java.time.ZoneId;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    static final String CONTENT_SECURITY_POLICY =
            "default-src 'self'; script-src 'self'; style-src 'self'; "
                    + "img-src 'self' data:; font-src 'self'; connect-src 'self'; "
                    + "object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'";

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public Clock clock(@Value("${app.timezone:Africa/Cairo}") String timezone) {
        return Clock.system(ZoneId.of(timezone));
    }

    @Bean
    public SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    @Bean
    public HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http,
                                           SessionRegistry sessionRegistry,
                                           TrustedBrowserLoginHandler loginSuccessHandler,
                                           LoginCodeSignIn loginCode,
                                           CurrentUserService currentUser) throws Exception {
        http
                .authenticationManager(loginCode.authenticationManager())
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY)))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/css/**", "/js/**", "/vendor/**", "/fonts/**", "/favicon*.svg", "/login", "/login/code", "/error").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        // Cashiers run the register and can look at the product list only.
                        .requestMatchers("/pos/**").hasAnyRole("ADMIN", "CASHIER")
                        .requestMatchers(HttpMethod.GET, "/products").hasAnyRole("ADMIN", "CASHIER")
                        .requestMatchers("/sales/*/receipt").hasAnyRole("ADMIN", "CASHIER")
                        // Everything else is admin territory.
                        .requestMatchers("/products/**", "/categories/**", "/inventory/**", "/sales/**", "/admin/**", "/account/code/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .sessionManagement(s -> s
                        .maximumSessions(-1)
                        .sessionRegistry(sessionRegistry)
                        .expiredSessionStrategy(e -> LoginPage.open(e.getRequest(), e.getResponse())))
                .requestCache(cache -> cache.requestCache(pagesOnly()))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(loginPage())
                        .accessDeniedHandler(expiredLoginOrForbidden()))
                .formLogin(form -> form
                        .loginPage("/login")
                        .successHandler(loginSuccessHandler)
                        .failureHandler(loginCode.passwordFailureHandler())
                        .permitAll())
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessUrl("/login?logout")
                        .permitAll());
        http.with(loginCode.codeForm());
        http.addFilterBefore(new ActiveUserFilter(currentUser), AuthorizationFilter.class);
        return http.build();
    }

    /**
     * After the login, the browser goes back to the page it asked for. Only a whole page may be remembered:
     * not a part of the register that htmx loads, and not the tab icon.
     */
    private static RequestCache pagesOnly() {
        RequestMatcher icon = PathPatternRequestMatcher.withDefaults().matcher("/favicon.*");
        HttpSessionRequestCache cache = new HttpSessionRequestCache();
        cache.setRequestMatcher(request -> HttpMethod.GET.matches(request.getMethod())
                && !LoginPage.isHtmx(request) && !icon.matches(request));
        return cache;
    }

    private static AuthenticationEntryPoint loginPage() {
        AuthenticationEntryPoint normalPage = new LoginUrlAuthenticationEntryPoint("/login");
        return (request, response, e) -> {
            if (LoginPage.isHtmx(request)) {
                LoginPage.open(request, response);
            } else {
                normalPage.commence(request, response, e);
            }
        };
    }

    /**
     * The CSRF token lives in the session, so after the login has expired a POST fails on the token first.
     * Nobody is signed in then, and the login page helps more than "access denied". Nothing is executed.
     */
    private static AccessDeniedHandler expiredLoginOrForbidden() {
        AccessDeniedHandler forbidden = new AccessDeniedHandlerImpl();
        return (request, response, e) -> {
            if (e instanceof CsrfException && SecurityContextHolder.getContext().getAuthentication() == null) {
                LoginPage.open(request, response);
            } else {
                forbidden.handle(request, response, e);
            }
        };
    }
}
