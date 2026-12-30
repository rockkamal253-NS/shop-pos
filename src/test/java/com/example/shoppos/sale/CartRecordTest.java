package com.example.shoppos.sale;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.session.HttpSessionDestroyedEvent;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Whatever leaves the cart without being sold, and every discount, leaves a row in the audit log. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CartRecordTest {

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
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EntityManager em;
    @Autowired
    private ApplicationEventPublisher events;

    private final MockHttpSession session = new MockHttpSession();
    private User cashier;
    private Product kettle;
    private Product teapot;

    @BeforeEach
    void setUp() {
        cashier = users.saveAndFlush(new User("cart_record", "hash", "Cart Record", Role.CASHIER));
        Category category = categories.save(new Category("Cart record"));
        kettle = products.saveAndFlush(product("Record Kettle", "CART-REC-1", category));
        teapot = products.saveAndFlush(product("Record Teapot", "CART-REC-2", category));
    }

    @Test
    void loweringAndRemovingAreRecorded_raisingIsNot() throws Exception {
        fill(kettle, 4);
        assertThat(rows()).isEmpty();

        send("/pos/cart/decrease/" + kettle.getId());
        send("/pos/cart/qty/" + kettle.getId(), "qty", "1");
        send("/pos/cart/remove/" + kettle.getId());
        send("/pos/cart/remove/" + kettle.getId()); // nothing left to remove

        assertThat(rows()).containsExactly(
                "CART_ITEM_REMOVED|PRODUCT|" + kettle.getId() + "|Record Kettle|quantity=4 -> 3 value=10.00",
                "CART_ITEM_REMOVED|PRODUCT|" + kettle.getId() + "|Record Kettle|quantity=3 -> 1 value=20.00",
                "CART_ITEM_REMOVED|PRODUCT|" + kettle.getId() + "|Record Kettle|quantity=1 -> 0 value=10.00");
    }

    @Test
    void quantityLoweredBecauseTheStockRanOutSaysSo() throws Exception {
        fill(kettle, 4);
        kettle.setStockQuantity(2);
        products.saveAndFlush(kettle);
        send("/pos/cart/increase/" + kettle.getId());
        kettle.setStockQuantity(0);
        products.saveAndFlush(kettle);
        send("/pos/cart/increase/" + kettle.getId());

        assertThat(rows()).containsExactly(
                "CART_ITEM_REMOVED|PRODUCT|" + kettle.getId() + "|Record Kettle|quantity=4 -> 2 value=20.00 reason=stock",
                "CART_ITEM_REMOVED|PRODUCT|" + kettle.getId() + "|Record Kettle|quantity=2 -> 0 value=20.00 reason=stock");
    }

    @Test
    void emptyingTheCartIsRecordedOnce() throws Exception {
        fill(kettle, 2);
        fill(teapot, 1);

        send("/pos/cart/clear");
        send("/pos/cart/clear"); // already empty

        assertThat(rows()).containsExactly("CART_CLEARED|null|null|null|units=3 value=30.00: Record Kettle x2, Record Teapot x1");
    }

    @Test
    void sessionThatEndsWithItemsIsRecordedForItsUser() throws Exception {
        fill(kettle, 2);

        // The server ends an expired session in its own thread, where nobody is signed in.
        events.publishEvent(new HttpSessionDestroyedEvent(session));

        assertThat(rows()).containsExactly("CART_ABANDONED|null|null|null|units=2 value=20.00: Record Kettle x2");
    }

    @Test
    void finishedSaleRecordsOnlyItsDiscount() throws Exception {
        fill(kettle, 2);
        send("/pos/cart/discount", "discountType", "PERCENT", "discountValue", "10");
        send("/pos/cart/payment/CARD");
        send("/pos/checkout");
        events.publishEvent(new HttpSessionDestroyedEvent(session));

        Long sale = jdbc.queryForObject("select id from sales where cashier_id = ?", Long.class, cashier.getId());
        assertThat(rows()).containsExactly("SALE_DISCOUNTED|SALE|" + sale + "|Sale #" + sale
                + "|type=PERCENT value=10.00 discount=2.00 total=18.00");
    }

    @Test
    void saleWithoutDiscountRecordsNothing() throws Exception {
        fill(kettle, 1);
        send("/pos/cart/payment/CARD");
        send("/pos/checkout");

        assertThat(jdbc.queryForObject("select count(*) from sales where cashier_id = ?", Long.class, cashier.getId())).isEqualTo(1);
        assertThat(rows()).isEmpty();
    }

    private List<String> rows() {
        em.flush();
        return jdbc.query("select * from audit_log where actor_username = 'cart_record' and actor_id = ? order by id",
                (r, i) -> r.getString("action") + "|" + r.getString("target_type") + "|" + r.getObject("target_id")
                        + "|" + r.getString("target_label") + "|" + r.getString("details"), cashier.getId());
    }

    private void fill(Product product, int quantity) throws Exception {
        for (int i = 0; i < quantity; i++) {
            send("/pos/cart/add/" + product.getId());
        }
        assertThat(carts.getCart(session).getItems()).containsEntry(product.getId(), quantity);
    }

    private void send(String url, String... params) throws Exception {
        // The first request puts the signed-in user into the session, as a real login does.
        mvc.perform(get("/pos").session(session).with(user(new UserPrincipal(cashier))));
        var request = post(url).session(session).with(user(new UserPrincipal(cashier))).with(csrf());
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        mvc.perform(request);
    }

    private static Product product(String name, String sku, Category category) {
        return new Product(name, sku, sku, category, new BigDecimal("5.00"), new BigDecimal("10.00"), 5, 1, true);
    }
}
