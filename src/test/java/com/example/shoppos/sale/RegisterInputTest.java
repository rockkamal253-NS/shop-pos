package com.example.shoppos.sale;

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
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What the cashier types, scans and taps must reach the cart, also when it happens quickly. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class RegisterInputTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private UserRepository users;
    @Autowired
    private CategoryRepository categories;
    @Autowired
    private ProductRepository products;
    @Autowired
    private CartService carts;

    private final MockHttpSession session = new MockHttpSession();
    private User cashier;
    private Product kettle;
    private Product teapot;

    @BeforeEach
    void setUp() {
        cashier = users.save(new User("register_input", "hash", "Register Input", Role.CASHIER));
        Category category = categories.save(new Category("Register input"));
        kettle = products.save(product("Zircon Kettle", "REG-IN-1", "990000000001", category));
        teapot = products.save(product("Zircon Teapot", "REG-IN-2", "990000000002", category));
    }

    @Test
    void everyTapOnPlusCounts_evenWhenSentFromTheSameOldPage() throws Exception {
        send("/pos/cart/add/" + kettle.getId());

        send("/pos/cart/increase/" + kettle.getId()).andExpect(status().isOk());
        send("/pos/cart/increase/" + kettle.getId()).andExpect(status().isOk());

        assertThat(quantityOf(kettle)).isEqualTo(3);
    }

    @Test
    void plusStopsAtTheStock() throws Exception {
        send("/pos/cart/qty/" + addAndGetId(kettle), "qty", "5");

        send("/pos/cart/increase/" + kettle.getId())
                .andExpect(header().string("HX-Trigger", containsString("Only 5 in stock.")));

        assertThat(quantityOf(kettle)).isEqualTo(5);
    }

    @Test
    void minusTakesOneAndRemovesTheLastOne_furtherTapsDoNothing() throws Exception {
        send("/pos/cart/qty/" + addAndGetId(kettle), "qty", "2");

        send("/pos/cart/decrease/" + kettle.getId());
        assertThat(quantityOf(kettle)).isEqualTo(1);

        send("/pos/cart/decrease/" + kettle.getId())
                .andExpect(header().string("HX-Trigger", containsString("Item removed.")));
        send("/pos/cart/decrease/" + kettle.getId()).andExpect(status().isOk());
        send("/pos/cart/increase/" + kettle.getId()).andExpect(status().isOk());
        assertThat(carts.getCart(session).isEmpty()).isTrue();
    }

    @Test
    void enterOnAName_keepsTheProductsFoundForIt() throws Exception {
        send("/pos/scan", "q", "zircon tea")
                .andExpect(header().string("HX-Trigger", containsString("No exact match")))
                .andExpect(content().string(containsString("Zircon Teapot")))
                .andExpect(content().string(not(containsString("Zircon Kettle"))))
                .andExpect(content().string(containsString("data-searched")));
        assertThat(carts.getCart(session).isEmpty()).isTrue();
    }

    @Test
    void scannedBarcode_showsTheNormalProductListAgain() throws Exception {
        send("/pos/scan", "q", teapot.getBarcode())
                .andExpect(header().string("HX-Trigger", containsString("Added")))
                .andExpect(content().string(not(containsString("data-searched"))));
        assertThat(quantityOf(teapot)).isEqualTo(1);
    }

    @Test
    void unitThatWasNotAdded_isAnErrorMessage() throws Exception {
        // The register keeps error messages on the screen, while a new "Added" message replaces the one before it.
        send("/pos/cart/qty/" + addAndGetId(kettle), "qty", "5");

        send("/pos/scan", "q", kettle.getBarcode())
                .andExpect(header().string("HX-Trigger", containsString("cart quantity not increased")))
                .andExpect(header().string("HX-Trigger", containsString("\"error\"")));
        send("/pos/scan", "q", "990000000009")
                .andExpect(header().string("HX-Trigger", containsString("\"error\"")));
        assertThat(quantityOf(kettle)).isEqualTo(5);
    }

    @Test
    void discountFieldStartsEmpty_soTypedDigitsAreNotMixedWithAZero() throws Exception {
        send("/pos/cart/discount", "discountType", "PERCENT")
                .andExpect(content().string(containsString("name=\"discountValue\"")))
                .andExpect(content().string(not(matchesPattern("(?s).*name=\"discountValue\"[^>]*value=\"0.*"))));
        send("/pos/cart/discount", "discountType", "PERCENT", "discountValue", "15")
                .andExpect(content().string(matchesPattern("(?s).*name=\"discountValue\"[^>]*value=\"15.00\".*")));
    }

    private static Product product(String name, String sku, String barcode, Category category) {
        return new Product(name, sku, barcode, category, new BigDecimal("5.00"), new BigDecimal("10.00"), 5, 1, true);
    }

    private Long addAndGetId(Product product) throws Exception {
        send("/pos/cart/add/" + product.getId());
        return product.getId();
    }

    private int quantityOf(Product product) {
        return carts.getCart(session).getItems().getOrDefault(product.getId(), 0);
    }

    private ResultActions send(String url, String... params) throws Exception {
        var request = post(url).session(session).with(user(new UserPrincipal(cashier))).with(csrf());
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request);
    }
}
