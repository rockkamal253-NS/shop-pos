package com.example.shoppos.common.web;

import com.example.shoppos.sale.SaleService;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The 404 and 500 pages are rendered by exception handlers, where the
 * {@code @ModelAttribute} in CurrentUserAdvice does not run. They must still show
 * the signed-in user's own name, role and menu, not the anonymous cashier layout.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ErrorPagesChromeTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @MockitoBean
    private SaleService saleService;

    private UserPrincipal admin() {
        return new UserPrincipal(users.save(new User("boss", "x", "Store Admin", Role.ADMIN)));
    }

    private UserPrincipal cashier() {
        return new UserPrincipal(users.save(new User("sara", "x", "Sara Hassan", Role.CASHIER)));
    }

    @Test
    void notFoundPageShowsAdminNameRoleAndMenu() throws Exception {
        mvc.perform(get("/no-such-file.png").with(user(admin())))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("Store Admin")))
                .andExpect(content().string(containsString("Administrator")))
                .andExpect(content().string(containsString("href=\"/admin/users\"")));
    }

    @Test
    void notFoundPageForCashierHasNoAdminMenu() throws Exception {
        mvc.perform(get("/no-such-file.png").with(user(cashier())))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("Sara Hassan")))
                .andExpect(content().string(not(containsString("href=\"/admin/users\""))));
    }

    @Test
    void serverErrorPageShowsAdminNameRoleAndMenu() throws Exception {
        when(saleService.search(any(), any(), any(), anyInt()))
                .thenThrow(new RuntimeException("boom"));

        mvc.perform(get("/sales").with(user(admin())))
                .andExpect(status().isInternalServerError())
                .andExpect(content().string(containsString("Store Admin")))
                .andExpect(content().string(containsString("Administrator")))
                .andExpect(content().string(containsString("href=\"/admin/users\"")))
                .andExpect(content().string(not(containsString("boom"))));
    }
}
