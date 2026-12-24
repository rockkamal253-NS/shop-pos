package com.example.shoppos.user;

import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class AppUserDetailsService implements UserDetailsService {

    private final UserRepository users;
    private final LoginAttemptService loginAttemptService;

    public AppUserDetailsService(UserRepository users, LoginAttemptService loginAttemptService) {
        this.users = users;
        this.loginAttemptService = loginAttemptService;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        return users.findByUsername(username)
                .map(user -> {
                    boolean trusted = TrustedBrowser.check(user.getId(), user.getPassword());
                    return new UserPrincipal(user, !loginAttemptService.isLocked(username, user.getRole(), trusted));
                })
                .orElseThrow(() -> new UsernameNotFoundException("Unknown user: " + username));
    }
}
