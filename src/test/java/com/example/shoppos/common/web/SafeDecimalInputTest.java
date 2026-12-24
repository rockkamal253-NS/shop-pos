package com.example.shoppos.common.web;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.sale.Cart;
import com.example.shoppos.sale.CartService;
import com.example.shoppos.sale.DiscountType;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SafeDecimalInputTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private ProductRepository products;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private org.springframework.core.convert.ConversionService mvcConversionService;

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
    void tenderRejectsHugeExponentAndLongNumberAndNegativeExponent() throws Exception {
        User cashier = createUser("sd_cashier", Role.CASHIER);
        MockHttpSession session = new MockHttpSession();

        for (String bad : List.of("1e1000000", "9".repeat(100_000), "1e-1000000")) {
            mvc.perform(post("/pos/cart/tender")
                            .session(session)
                            .with(user(new UserPrincipal(cashier)))
                            .with(csrf())
                            .header("HX-Request", "true")
                            .param("amount", bad))
                    .andExpect(status().isOk())
                    .andExpect(header().string("HX-Trigger", containsString("Invalid value")));

            Cart cart = (Cart) session.getAttribute(CartService.SESSION_KEY);
            assertThat(cart == null ? null : cart.getCashTendered()).isNull();
        }
    }

    @Test
    void discountRejectsHugeExponent() throws Exception {
        User cashier = createUser("sd_disc", Role.CASHIER);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/discount")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf())
                        .header("HX-Request", "true")
                        .param("discountType", "NONE")
                        .param("discountValue", "1e1000000"))
                .andExpect(status().isOk())
                .andExpect(header().string("HX-Trigger", containsString("Invalid value")));

        Cart cart = (Cart) session.getAttribute(CartService.SESSION_KEY);
        if (cart != null) {
            assertThat(cart.getDiscountType()).isEqualTo(DiscountType.NONE);
            assertThat(cart.getDiscountValue()).isNull();
        }
    }

    @Test
    void validTendersAndEmptyClearAndBusinessLimitStillWork() throws Exception {
        User cashier = createUser("sd_ok", Role.CASHIER);
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/pos/cart/tender")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf())
                        .header("HX-Request", "true")
                        .param("amount", "100"))
                .andExpect(status().isOk());
        assertThat(((Cart) session.getAttribute(CartService.SESSION_KEY)).getCashTendered())
                .isEqualByComparingTo("100.00");

        mvc.perform(post("/pos/cart/tender")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf())
                        .header("HX-Request", "true")
                        .param("amount", "99.50"))
                .andExpect(status().isOk());
        assertThat(((Cart) session.getAttribute(CartService.SESSION_KEY)).getCashTendered())
                .isEqualByComparingTo("99.50");

        mvc.perform(post("/pos/cart/tender")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf())
                        .header("HX-Request", "true")
                        .param("amount", ""))
                .andExpect(status().isOk());
        assertThat(((Cart) session.getAttribute(CartService.SESSION_KEY)).getCashTendered()).isNull();

        mvc.perform(post("/pos/cart/tender")
                        .session(session)
                        .with(user(new UserPrincipal(cashier)))
                        .with(csrf())
                        .header("HX-Request", "true")
                        .param("amount", "10000000000"))
                .andExpect(status().isOk())
                .andExpect(header().string("HX-Trigger", containsString("Amount is too large.")));
    }

    @Test
    void productCreateRejectsTinyExponentCostPriceWithFieldError() throws Exception {
        User admin = createUser("sd_admin", Role.ADMIN);
        Category category = categories.save(new Category("SD Cat " + UUID.randomUUID().toString().substring(0, 6)));
        long countBefore = products.count();
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);

        try {
            mvc.perform(post("/products")
                            .with(user(new UserPrincipal(admin)))
                            .with(csrf())
                            .param("name", "Bad Cost " + suffix)
                            .param("sku", "SKU-" + suffix)
                            .param("barcode", "BC-" + suffix)
                            .param("categoryId", category.getId().toString())
                            .param("costPrice", "1e-1000000")
                            .param("sellPrice", "10.00")
                            .param("stockQuantity", "1")
                            .param("lowStockThreshold", "0"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("product/form"))
                    .andExpect(model().attributeHasFieldErrors("form", "costPrice"));

            assertThat(products.count()).isEqualTo(countBefore);
        } finally {
            products.findAll().stream()
                    .filter(p -> ("SKU-" + suffix).equals(p.getSku()))
                    .forEach(products::delete);
            categories.delete(category);
        }
    }

    @Test
    void mvcConversionServiceUsesSafeDecimalConverter() {
        assertThatThrownBy(() -> mvcConversionService.convert("1e1000000", BigDecimal.class))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .hasRootCauseMessage("Number is out of range.");
    }

    @Test
    void converterUnitCases() {
        SafeDecimalConverter converter = new SafeDecimalConverter();

        assertThat(converter.convert(" 1 000.50 ")).isEqualByComparingTo(new BigDecimal("1000.50"));
        assertThat(converter.convert("")).isNull();
        assertThat(converter.convert("   ")).isNull();

        // 39 leading zeros + "1" = 40 chars -> accepted
        assertThat(converter.convert("0".repeat(39) + "1")).isEqualByComparingTo(BigDecimal.ONE);
        // 40 leading zeros + "1" = 41 chars -> refused
        assertThatThrownBy(() -> converter.convert("0".repeat(40) + "1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Number is too long.");

        assertThatThrownBy(() -> converter.convert("1e20"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Number is out of range.");
        assertThatThrownBy(() -> converter.convert("1e21"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Number is out of range.");

        assertThat(converter.convert("1e19")).isEqualByComparingTo(new BigDecimal("1e19"));

        assertThatThrownBy(() -> converter.convert("abc"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
