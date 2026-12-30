package com.example.shoppos.sale;

import com.example.shoppos.AsAdmin;
import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The database refuses sales that cannot be true, whoever sends them. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:salerules;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class SaleRulesTest {

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    UserRepository users;
    @Autowired
    CategoryRepository categories;
    @Autowired
    ProductRepository products;
    @Autowired
    SaleService sales;
    @Autowired
    SaleReturnService returns;

    User admin;
    Category category;
    Product tea;
    Sale sale;

    @BeforeEach
    void sellTwo() {
        admin = users.findByUsername("rules_admin").orElseGet(() ->
                users.save(new User("rules_admin", "hash", "Rules", Role.ADMIN)));
        category = categories.save(new Category("Rules " + System.nanoTime()));
        String code = "rules-" + System.nanoTime();
        tea = products.save(new Product("Rules tea", code, code, category, new BigDecimal("5.00"), new BigDecimal("10.00"), 50, 1, true));
        sale = sell();
    }

    Sale sell() {
        Cart cart = new Cart();
        cart.getItems().put(tea.getId(), 2);
        cart.setPaymentMethod(PaymentMethod.CARD);
        cart.setDiscountType(DiscountType.AMOUNT);
        cart.setDiscountValue(new BigDecimal("1.00"));
        return sales.completeSale(cart, admin);
    }

    void returnOne(Sale returned) {
        SaleReturnForm.Line line = new SaleReturnForm.Line();
        line.setSaleItemId(jdbc.queryForObject("select id from sale_items where sale_id = ?", Long.class, returned.getId()));
        line.setQuantity(1);
        SaleReturnForm form = new SaleReturnForm();
        form.setVersion(jdbc.queryForObject("select version from sales where id = ?", Long.class, returned.getId()));
        form.setReason("broken");
        form.setLines(List.of(line));
        AsAdmin.run(() -> returns.returnItems(returned.getId(), form, admin));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "insert into sales (cashier_id, subtotal, discount_type, discount_amount, total, payment_method, status) "
                    + "select cashier_id, -5, 'NONE', 0, -5, 'CARD', 'COMPLETED' from sales where id = ?",
            "insert into sales (cashier_id, subtotal, discount_type, discount_amount, total, payment_method, status) "
                    + "select cashier_id, 5, 'NONE', 0, 9999, 'CARD', 'COMPLETED' from sales where id = ?",
            "insert into sales (cashier_id, subtotal, discount_type, discount_amount, total, payment_method, status) "
                    + "select cashier_id, 5, 'AMOUNT', 6, -1, 'CARD', 'COMPLETED' from sales where id = ?",
            "insert into sales (cashier_id, subtotal, discount_type, discount_amount, total, payment_method, status) "
                    + "select cashier_id, 5, 'NONE', 0, 5, 'CARD', 'VOIDED' from sales where id = ?",
            "insert into sale_items (sale_id, product_id, product_name, product_sku, unit_price, quantity, line_total) "
                    + "select sale_id, product_id, 'x', 'x', 10, 2, 5 from sale_items where sale_id = ?"})
    void impossibleSaleIsRefused(String sql) {
        assertThatThrownBy(() -> jdbc.update(sql, sale.getId())).isInstanceOf(DataIntegrityViolationException.class);
    }
}
