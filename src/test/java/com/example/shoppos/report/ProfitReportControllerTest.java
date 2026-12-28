package com.example.shoppos.report;

import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ProfitReportControllerTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    private UserPrincipal principal(Role role) {
        User u = new User("test_" + role.name().toLowerCase(), "hash", "Test " + role.name(), role);
        return new UserPrincipal(users.save(u));
    }

    @Test
    void anonymousUserIsRedirectedToLogin() throws Exception {
        mvc.perform(get("/admin/reports/profit"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    void cashierGetsForbidden() throws Exception {
        mvc.perform(get("/admin/reports/profit").with(user(principal(Role.CASHIER))))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminGetsOkAndReportView() throws Exception {
        mvc.perform(get("/admin/reports/profit").with(user(principal(Role.ADMIN))))
                .andExpect(status().isOk())
                .andExpect(view().name("report/profit"))
                .andExpect(content().string(containsString("Profit")));
    }

    @Test
    void fromAfterToShowsValidationMessage() throws Exception {
        mvc.perform(get("/admin/reports/profit")
                        .param("from", "2026-05-10")
                        .param("to", "2026-05-01")
                        .with(user(principal(Role.ADMIN))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("The start date must be on or before the end date.")));
    }

    @Test
    void invalidDateParameterDoesNotReturn500() throws Exception {
        mvc.perform(get("/admin/reports/profit")
                        .param("from", "abc")
                        .with(user(principal(Role.ADMIN))))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void adminNavShowsProfitLinkAndCashierNavDoesNot() throws Exception {
        mvc.perform(get("/admin/reports/profit").with(user(principal(Role.ADMIN))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/admin/reports/profit")));

        mvc.perform(get("/pos").with(user(principal(Role.CASHIER))))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/admin/reports/profit"))));
    }
}
