package com.example.shoppos.product;

import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A refused product form comes back complete: with the error, the typed values and the category list. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ProductFormErrorsTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    @Autowired
    private UserRepository users;

    private Category category;
    private Product product;

    @BeforeEach
    void setUp() {
        category = categories.saveAndFlush(new Category("Form error test"));
        product = products.saveAndFlush(new Product("Form tea", "FORM-1", "FORM-1", category,
                BigDecimal.ONE, BigDecimal.TEN, 5, 1, true));
    }

    private UserPrincipal admin() {
        return new UserPrincipal(users.findByUsername("admin").orElseThrow());
    }

    private Map<String, String> goodValues() {
        return new LinkedHashMap<>(Map.of("name", "Typed name", "sku", "FORM-2",
                "barcode", "FORM-2", "categoryId", category.getId().toString(), "costPrice", "1", "sellPrice", "2",
                "stockQuantity", "5", "lowStockThreshold", "1", "active", "true"));
    }

    private void assertRefused(String url, String field, String value) throws Exception {
        Map<String, String> values = goodValues();
        values.put(field, value);
        var request = post(url).with(csrf()).with(user(admin()));
        values.forEach(request::param);
        String html = mvc.perform(request).andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", field))
                .andReturn().getResponse().getContentAsString();
        assertThat(html.trim()).as(url + " " + field).endsWith("</html>");
        assertThat(html).as(url + " " + field)
                .contains("action=\"" + url + "\"", "class=\"field-error\"", "Form error test");
        if (!field.equals("name")) {
            assertThat(html).as(url + " " + field).contains("value=\"Typed name\"");
        }
    }

    @Test
    void everyWrongFieldShowsTheFormAgain() throws Exception {
        for (String url : new String[]{"/products", "/products/" + product.getId()}) {
            assertRefused(url, "name", " ");
            assertRefused(url, "sku", "");
            assertRefused(url, "barcode", "x".repeat(51));
            assertRefused(url, "categoryId", "");
            assertRefused(url, "costPrice", "-1");
            assertRefused(url, "sellPrice", "abc");
            assertRefused(url, "lowStockThreshold", "-1");
        }
        assertRefused("/products", "sku", "form-1");
        assertRefused("/products", "stockQuantity", "-1");
        assertThat(products.findById(product.getId()).orElseThrow().getName()).isEqualTo("Form tea");
    }

    @Test
    void newAndEditPagesAreComplete() throws Exception {
        for (String url : new String[]{"/products/new", "/products/" + product.getId() + "/edit"}) {
            String html = mvc.perform(get(url).with(user(admin()))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(html.trim()).endsWith("</html>");
            assertThat(html).contains("Form error test", "name=\"sellPrice\"");
        }
    }

    @Test
    void productWithoutHistoryCanBeDeleted() throws Exception {
        mvc.perform(post("/products/" + product.getId() + "/delete").with(csrf()).with(user(admin()))).andExpect(redirectedUrl("/products"));
        assertThat(products.existsById(product.getId())).isFalse();
    }
}
