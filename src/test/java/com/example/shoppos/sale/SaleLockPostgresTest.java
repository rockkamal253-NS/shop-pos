package com.example.shoppos.sale;

import com.example.shoppos.AsAdmin;
import com.example.shoppos.product.Category;
import com.example.shoppos.product.Product;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** On PostgreSQL saved sales, returns and closings cannot be changed, except to void a sale (migration V12). */
@Testcontainers(disabledWithoutDocker = true)
class SaleLockPostgresTest extends SaleRulesTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "update sales set subtotal = 3, discount_amount = 0, total = 3",
            "update sales set created_at = created_at - interval '1 day'",
            "update sales set cashier_id = cashier_id + 1",
            "delete from sales", "truncate sales cascade",
            "update sale_items set quantity = 1, line_total = 10", "delete from sale_items", "truncate sale_items cascade",
            "update sale_returns set refund_amount = 0", "delete from sale_returns", "truncate sale_returns cascade",
            "update sale_return_items set restocked = false", "delete from sale_return_items", "truncate sale_return_items",
            "update day_closings set counted_cash = 0", "delete from day_closings", "truncate day_closings"})
    void savedSalesCannotBeChanged(String sql) {
        returnOne(sale);

        assertThatThrownBy(() -> jdbc.execute(sql)).hasMessageContaining("history cannot be changed");
    }

    @Test
    void voidAndReturnStillWork_butAVoidCannotBeUndone() {
        returnOne(sale);
        Sale wrong = sell();
        AsAdmin.run(() -> sales.voidSale(wrong.getId(), admin, "wrong"));

        assertThat(jdbc.queryForObject("select status from sales where id = ?", String.class, wrong.getId())).isEqualTo("VOIDED");
        assertThatThrownBy(() -> jdbc.update("update sales set status = 'COMPLETED', voided_at = null, voided_by_id = null where id = ?",
                wrong.getId())).hasMessageContaining("history cannot be changed");
        assertThatThrownBy(() -> jdbc.update("update sales set void_reason = 'other' where id = ?", wrong.getId()))
                .hasMessageContaining("history cannot be changed");
    }

    @Test
    void sameCodeOrNameInOtherLettersIsRefused() {
        String sku = tea.getSku();
        assertThatThrownBy(() -> products.save(product(sku.toUpperCase(), "other-barcode")))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> products.save(product("other-sku", sku.toUpperCase())))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> categories.save(new Category(category.getName().toUpperCase())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void updateNamesTheDuplicatesThatMustBeCorrectedFirst() {
        jdbc.execute("create database old_shop");
        String url = postgres.getJdbcUrl().replace("/" + postgres.getDatabaseName(), "/old_shop");
        migrate(url, "10");
        JdbcTemplate old = new JdbcTemplate(new DriverManagerDataSource(url, postgres.getUsername(), postgres.getPassword()));
        old.update("insert into categories (name) values ('Old')");
        for (String sku : new String[]{"dup-1", "DUP-1"}) {
            old.update("insert into products (name, sku, barcode, category_id, cost_price, sell_price) select 'Old', ?, ?, id, 1, 2 from categories",
                    sku, "bar" + sku.hashCode());
        }

        assertThatThrownBy(() -> migrate(url, "latest")).hasMessageContaining("DUP-1").hasMessageContaining("dup-1");

        old.update("update products set sku = 'dup-2' where sku = 'DUP-1'");
        migrate(url, "latest");
    }

    private Product product(String sku, String barcode) {
        return new Product("Other", sku, barcode, category, new BigDecimal("5.00"), new BigDecimal("10.00"), 5, 1, true);
    }

    private static void migrate(String url, String target) {
        Flyway.configure().dataSource(url, postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration", "classpath:db/postgresql").target(target).load().migrate();
    }
}
