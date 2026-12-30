package com.example.shoppos.sale;

import com.example.shoppos.common.SignedInUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.session.HttpSessionDestroyedEvent;
import org.springframework.stereotype.Component;

import java.util.Objects;

/** Records a cart that still has items when its session ends: sign-out, expired login or disabled account. */
@Component
public class AbandonedCartListener {

    private static final Logger log = LoggerFactory.getLogger(AbandonedCartListener.class);

    private final CartService carts;

    public AbandonedCartListener(CartService carts) {
        this.carts = carts;
    }

    @EventListener
    public void sessionEnded(HttpSessionDestroyedEvent event) {
        if (!(event.getSession().getAttribute(CartService.SESSION_KEY) instanceof Cart cart)) {
            return;
        }
        // An expired session ends in a thread of the server, so the user comes from the session itself.
        SignedInUser user = event.getSecurityContexts().stream()
                .map(SecurityContext::getAuthentication)
                .filter(Objects::nonNull)
                .map(Authentication::getPrincipal)
                .filter(SignedInUser.class::isInstance)
                .map(SignedInUser.class::cast)
                .findFirst().orElse(null);
        try {
            carts.recordAbandoned(cart, user);
        } catch (RuntimeException e) {
            // The session ends in any case, so the sign-out must not fail.
            log.error("Could not record an abandoned cart", e);
        }
    }
}
