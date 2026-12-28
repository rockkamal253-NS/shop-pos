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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Spaces around a value and other letter case do not make it a new value. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class DuplicateValuesTest {

    private static final String[] SAME_AS_FIRST = {"dup-1", "dup-1 ", " dup-1", "DUP-1 ", "\tDup-1"};

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    @Autowired
    private UserRepository users;

    private Category first;
    private Category second;
    private Product other;

    @BeforeEach
    void setUp() {
        first = categories.saveAndFlush(new Category("DUP-1"));
        second = categories.saveAndFlush(new Category("Other"));
        products.saveAndFlush(new Product("First", "DUP-1", "DUP-1", first,
                BigDecimal.ONE, BigDecimal.TEN, 5, 1, true));
        other = products.saveAndFlush(new Product("Other", "OTHER-1", "OTHER-1", first,
                BigDecimal.ONE, BigDecimal.TEN, 5, 1, true));
    }

    private ResultActions send(String url, String... params) throws Exception {
        var request = post(url).with(csrf()).with(user(new UserPrincipal(users.findByUsername("admin").orElseThrow())));
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request);
    }

    private ResultActions sendProduct(String url, String sku, String barcode) throws Exception {
        return send(url, "name", "Item", "sku", sku, "barcode", barcode, "categoryId", first.getId().toString(),
                "costPrice", "1", "sellPrice", "2", "stockQuantity", "5", "lowStockThreshold", "1", "active", "true");
    }

    @Test
    void skuAndBarcodeAreRefused() throws Exception {
        for (String value : SAME_AS_FIRST) {
            for (String url : new String[]{"/products", "/products/" + other.getId()}) {
                sendProduct(url, value, "NEW-1")
                        .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("form", "sku"));
                sendProduct(url, "NEW-1", value)
                        .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("form", "barcode"));
            }
        }
    }

    @Test
    void categoryNameIsRefused() throws Exception {
        for (String value : SAME_AS_FIRST) {
            for (String url : new String[]{"/categories", "/categories/" + second.getId()}) {
                send(url, "name", value)
                        .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("form", "name"));
            }
        }
    }

    @Test
    void ownValuesWithSpacesAreStillAccepted() throws Exception {
        sendProduct("/products/" + other.getId(), " other-1 ", " other-1 ").andExpect(redirectedUrl("/products"));
        send("/categories/" + second.getId(), "name", " other ").andExpect(redirectedUrl("/categories"));
    }

    @Test
    void scanningTheSkuInAnyCaseAddsTheProduct() throws Exception {
        send("/pos/scan", "q", "dup-1")
                .andExpect(status().isOk())
                .andExpect(header().string("HX-Trigger", containsString("Added First")));
    }
}
