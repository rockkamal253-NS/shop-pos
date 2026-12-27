package com.example.shoppos.audit;

import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AuditControllerTest {

    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final Pattern NEXT_LINK = Pattern.compile("<a\\s+[^>]*href=\"([^\"]+)\"[^>]*>(?:(?!</a>).)*Next(?:(?!</a>).)*</a>", Pattern.DOTALL);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditRepository auditRepository;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    private UserPrincipal adminPrincipal;
    private UserPrincipal cashierPrincipal;

    @BeforeEach
    void setUp() {
        int id = SEQ.incrementAndGet();
        User admin = users.save(new User("aud_admin_" + id, encoder.encode("SecretPass123"), "Audit Admin", Role.ADMIN));
        User cashier = users.save(new User("aud_cashier_" + id, encoder.encode("SecretPass123"), "Audit Cashier", Role.CASHIER));
        adminPrincipal = new UserPrincipal(admin);
        cashierPrincipal = new UserPrincipal(cashier);
    }

    @Test
    void adminGets200WithAuditListViewAndMenuLink() throws Exception {
        mockMvc.perform(get("/admin/audit").with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(view().name("audit/list"))
                .andExpect(content().string(containsString("Audit Log")));
    }

    @Test
    void cashierGets403AndMenuHidesAuditLog() throws Exception {
        mockMvc.perform(get("/admin/audit").with(user(cashierPrincipal)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/pos").with(user(cashierPrincipal)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/admin/audit"))));
    }

    @Test
    void anonymousRedirectsToLogin() throws Exception {
        mockMvc.perform(get("/admin/audit"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    void postToAuditChangesNothingAndDoesNotSucceed() throws Exception {
        long before = auditRepository.count();
        int status = mockMvc.perform(post("/admin/audit").with(user(adminPrincipal)).with(csrf()))
                .andReturn().getResponse().getStatus();
        assertThat(status).isGreaterThanOrEqualTo(400);
        assertThat(auditRepository.count()).isEqualTo(before);
    }

    @Test
    void invalidFiltersAndReversedDatesReturn200WithMessage() throws Exception {
        mockMvc.perform(get("/admin/audit").param("from", "abc").with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(view().name("audit/list"))
                .andExpect(content().string(containsString("One of the filters is not valid.")));

        mockMvc.perform(get("/admin/audit").param("action", "abc").with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(view().name("audit/list"))
                .andExpect(content().string(containsString("One of the filters is not valid.")));

        mockMvc.perform(get("/admin/audit")
                        .param("from", "2026-12-20")
                        .param("to", "2026-12-10")
                        .with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andExpect(view().name("audit/list"))
                .andExpect(content().string(containsString("The start date must be on or before the end date.")));
    }

    @Test
    void escapesXssAndFormatsTargetLinksAndFallback() throws Exception {
        String actor = "xssuser" + SEQ.incrementAndGet();
        LocalDateTime t = LocalDateTime.of(2026, 12, 15, 10, 0);
        auditRepository.saveAndFlush(new AuditEntry(t.plusMinutes(2), actor, null,
                AuditAction.PRODUCT_UPDATED, "PRODUCT", 99L,
                "<script>alert(1)</script>", "detail <script>alert(1)</script>"));
        auditRepository.saveAndFlush(new AuditEntry(t.plusMinutes(1), actor, null,
                AuditAction.SALE_VOIDED, "SALE", 42L,
                "Sale #42", "Wrong item"));
        auditRepository.saveAndFlush(new AuditEntry(t, actor, null,
                AuditAction.USER_DISABLED, "USER", 7L,
                null, "Left shop"));

        String html = mockMvc.perform(get("/admin/audit").param("user", actor).with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("<script>alert(1)</script>");
        assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
        assertThat(html).contains("href=\"/sales/42\"");
        assertThat(html).doesNotContain("href=\"/products/99");
        assertThat(html).contains("USER #7");
    }

    @Test
    void pagerLinksKeepAllFilters() throws Exception {
        String actor = "pguser" + SEQ.incrementAndGet();
        LocalDateTime base = LocalDateTime.of(2026, 12, 15, 10, 0);
        for (int i = 0; i < 51; i++) {
            auditRepository.saveAndFlush(new AuditEntry(base.plusMinutes(i), actor, null,
                    AuditAction.SALE_VOIDED, "SALE", (long) i, "Sale #" + i, "Reason"));
        }

        String html = mockMvc.perform(get("/admin/audit")
                        .param("from", "2026-12-15")
                        .param("to", "2026-12-15")
                        .param("user", actor)
                        .param("action", "SALE_VOIDED")
                        .with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        Matcher m = NEXT_LINK.matcher(html);
        assertThat(m.find()).isTrue();
        String href = m.group(1);
        assertThat(href)
                .contains("from=2026-12-15")
                .contains("to=2026-12-15")
                .contains("user=" + actor)
                .contains("action=SALE_VOIDED")
                .contains("page=1");
    }
}
