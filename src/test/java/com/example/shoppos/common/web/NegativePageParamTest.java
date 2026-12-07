package com.example.shoppos.common.web;

import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A negative page number in the URL shows the first page instead of a 500 error. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NegativePageParamTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    private User admin;

    @BeforeEach
    void setUp() {
        String s = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        admin = users.save(new User("np_admin_" + s, encoder.encode("SecretPass123"), "Admin " + s, Role.ADMIN));
    }

    @AfterEach
    void tearDown() {
        users.findById(admin.getId()).ifPresent(users::delete);
    }

    @Test
    void salesListWithNegativePageReturns200() throws Exception {
        mvc.perform(get("/sales").param("page", "-1").with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk());
    }

    @Test
    void productListWithNegativePageReturns200() throws Exception {
        mvc.perform(get("/products").param("page", "-1").with(user(new UserPrincipal(admin))))
                .andExpect(status().isOk());
    }
}
