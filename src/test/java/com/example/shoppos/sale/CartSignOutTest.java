package com.example.shoppos.sale;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Signing out with items in the cart, with a real server: MockMvc does not report the end of a session. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class CartSignOutTest {

    private static final String PASSWORD = "Falcon-7741-cc";

    @LocalServerPort
    private int port;
    @Autowired
    private UserRepository users;
    @Autowired
    private CategoryRepository categories;
    @Autowired
    private ProductRepository products;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
            .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();

    @AfterEach
    void cleanUp() {
        client.close();
        jdbc.update("delete from audit_log where actor_username = 'sign_out_cashier'");
        jdbc.update("delete from products where sku = 'SIGN-OUT-1'");
        jdbc.update("delete from categories where name = 'Sign out'");
        jdbc.update("delete from users where username = 'sign_out_cashier'");
    }

    @Test
    void signingOutWithItemsIsRecordedForTheCashier() throws Exception {
        User cashier = users.save(new User("sign_out_cashier", encoder.encode(PASSWORD), "Sign Out", Role.CASHIER));
        Category category = categories.save(new Category("Sign out"));
        Product product = products.save(new Product("Sign out tea", "SIGN-OUT-1", "SIGN-OUT-1", category,
                new BigDecimal("5.00"), new BigDecimal("12.50"), 5, 1, true));

        String register = post("/login", token(send(request("/login").build())),
                "&username=sign_out_cashier&password=" + PASSWORD);
        assertThat(register).contains("cart-panel");
        assertThat(post("/pos/cart/add/" + product.getId(), token(register), "")).contains("Sign out tea");
        post("/logout", token(register), "");

        assertThat(jdbc.queryForList("select details from audit_log where action = 'CART_ABANDONED' and actor_id = ?",
                String.class, cashier.getId())).containsExactly("units=1 value=12.50: Sign out tea x1");
    }

    private String post(String path, String token, String fields) throws Exception {
        return send(request(path).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("_csrf=" + URLEncoder.encode(token, StandardCharsets.UTF_8) + fields))
                .build());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    }

    private String send(HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString()).body();
    }

    private static String token(String html) {
        Matcher m = Pattern.compile("name=\"_csrf\"[^>]*(?:value|content)=\"([^\"]+)\"").matcher(html);
        assertThat(m.find()).isTrue();
        return m.group(1);
    }
}
