package com.example.shoppos.common.web;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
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

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PagerTest {

    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final Pattern PREV_LINK = Pattern.compile("<a\\s+[^>]*href=\"([^\"]+)\"[^>]*>(?:(?!</a>).)*Prev\\s*</a>", Pattern.DOTALL);
    private static final Pattern NEXT_LINK = Pattern.compile("<a\\s+[^>]*href=\"([^\"]+)\"[^>]*>(?:(?!</a>).)*Next(?:(?!</a>).)*</a>", Pattern.DOTALL);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ProductRepository products;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    private UserPrincipal adminPrincipal;
    private String prefix;
    private String encodedPrefix;

    @BeforeEach
    void setUp() {
        int id = SEQ.incrementAndGet();
        prefix = "PGR&TST-" + id + "-";
        encodedPrefix = URLEncoder.encode(prefix, StandardCharsets.UTF_8);

        User admin = users.save(new User("pgr_admin_" + id, encoder.encode("SecretPass123"), "Pager Admin", Role.ADMIN));
        adminPrincipal = new UserPrincipal(admin);

        Category cat = categories.save(new Category("Pager Cat " + id));
        for (int i = 1; i <= 45; i++) {
            String n = String.format("%02d", i);
            products.save(new Product(prefix + n, "PGR-SKU-" + id + "-" + n, "PGR-BC-" + id + "-" + n, cat,
                    new BigDecimal("1.00"), new BigDecimal("2.00"), 10, 5, true));
        }
    }

    @Test
    void page0PrevIs0AndNextIs1AndKeepsEncodedFilter() throws Exception {
        String html = mockMvc.perform(get("/products")
                        .param("q", prefix)
                        .param("page", "0")
                        .with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(extractHref(PREV_LINK, html)).contains("q=" + encodedPrefix).contains("page=0");
        assertThat(extractHref(NEXT_LINK, html)).contains("q=" + encodedPrefix).contains("page=1");
    }

    @Test
    void page1PrevIs0AndNextIs2AndKeepsEncodedFilter() throws Exception {
        String html = mockMvc.perform(get("/products")
                        .param("q", prefix)
                        .param("page", "1")
                        .with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(extractHref(PREV_LINK, html)).contains("q=" + encodedPrefix).contains("page=0");
        assertThat(extractHref(NEXT_LINK, html)).contains("q=" + encodedPrefix).contains("page=2");
    }

    @Test
    void page2PrevIs1AndNextIs2AndKeepsEncodedFilter() throws Exception {
        String html = mockMvc.perform(get("/products")
                        .param("q", prefix)
                        .param("page", "2")
                        .with(user(adminPrincipal)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(extractHref(PREV_LINK, html)).contains("q=" + encodedPrefix).contains("page=1");
        assertThat(extractHref(NEXT_LINK, html)).contains("q=" + encodedPrefix).contains("page=2");
    }

    private static String extractHref(Pattern pattern, String html) {
        Matcher m = pattern.matcher(html);
        assertThat(m.find()).as("Expected link matching %s in HTML", pattern).isTrue();
        return m.group(1);
    }
}
