package com.example.shoppos.dashboard;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** The dashboard lists only 10 low products, but its number must count all of them. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class LowStockCountTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    @Autowired
    private UserRepository users;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void theNumberCountsEveryLowProduct() throws Exception {
        jdbc.update("update products set active = false");
        Category category = categories.save(new Category("Low stock count"));
        for (int i = 1; i <= 12; i++) {
            save(category, i, 1, true);
        }
        save(category, 13, 1, false); // inactive
        save(category, 14, 9, true);  // enough stock
        products.flush();

        String html = mvc.perform(get("/admin/dashboard")
                        .with(user(new UserPrincipal(users.findByUsername("admin").orElseThrow()))))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).containsPattern("Low-stock alerts</p>[\\s\\S]{0,900}tabular-nums text-slate-900\">12</p>");
        assertThat(html).contains("10 of 12, lowest first");
        assertThat(html.trim()).endsWith("</html>");
    }

    private void save(Category category, int number, int stock, boolean active) {
        products.save(new Product("Low " + number, "LOWC-" + number, "LOWC-" + number, category,
                BigDecimal.ONE, BigDecimal.TEN, stock, 5, active));
    }
}
