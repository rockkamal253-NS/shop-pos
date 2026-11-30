package com.example.shoppos.common.web;

import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TypeMismatchHandlingTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        try {
            for (Long userId : createdUserIds) {
                users.findById(userId).ifPresent(users::delete);
            }
        } finally {
            createdUserIds.clear();
        }
    }

    private User createUser(String prefix, Role role) {
        String s = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        User u = users.save(new User(prefix + "_" + s, encoder.encode("SecretPass123"), "User_" + s, role));
        createdUserIds.add(u.getId());
        return u;
    }

    @Test
    void invalidRoleOnCreateUser_redirectsWithToastErrorWithoutEchoingBadValue() throws Exception {
        User admin = createUser("tm_admin", Role.ADMIN);
        long countBefore = users.count();

        MvcResult result = mvc.perform(post("/admin/users")
                        .with(user(new UserPrincipal(admin)))
                        .with(csrf())
                        .header("Referer", "http://localhost/admin/users")
                        .param("username", "tm_user_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8))
                        .param("displayName", "TypeMismatch User")
                        .param("password", "ValidPass123")
                        .param("confirmPassword", "ValidPass123")
                        .param("role", "SUPERUSER"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("toastError"))
                .andReturn();

        Object toastError = result.getFlashMap().get("toastError");
        assertThat(toastError).isNotNull();
        assertThat(toastError.toString()).doesNotContain("SUPERUSER");
        assertThat(users.count()).isEqualTo(countBefore);
    }

    @Test
    void invalidPaymentMethodOnPos_returnsFriendlyErrorWithout500OrEchoingBadValue() throws Exception {
        User cashier = createUser("tm_cashier", Role.CASHIER);

        mvc.perform(post("/pos/cart/payment/BITCOIN")
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf())
                        .header("HX-Request", "true")
                        .header("Referer", "http://localhost/pos"))
                .andExpect(status().isOk())
                .andExpect(header().string("HX-Trigger", containsString("error")))
                .andExpect(header().string("HX-Trigger", not(containsString("BITCOIN"))));
    }
}
