package com.example.shoppos;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.UserAdminService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.math.BigDecimal;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Stops and starts the whole app, with sessions kept in a file as in production. */
class RestartTest {

    private static final String PASSWORD = "Falcon-5521-bb";
    private static final Pattern CSRF =
            Pattern.compile("name=\"_csrf\"[^>]*?(?:value|content)=\"([^\"]+)\"");

    @TempDir
    private Path dir;

    private ConfigurableApplicationContext app;
    private int port;

    @AfterEach
    void stop() {
        if (app != null) {
            app.close();
        }
    }

    private void start() {
        app = new SpringApplicationBuilder(ShopPosApplication.class).run(
                "--spring.profiles.active=test",
                "--server.port=0",
                "--server.address=127.0.0.1",
                "--spring.datasource.url=jdbc:h2:file:" + dir.toString().replace('\\', '/') + "/db",
                "--server.servlet.session.persistent=true",
                "--server.servlet.session.store-dir=" + dir.resolve("sessions"));
        port = Integer.parseInt(app.getEnvironment().getProperty("local.server.port"));
    }

    private Path sessionFile() {
        return dir.resolve("sessions").resolve("SESSIONS.ser");
    }

    @Test
    void loginAndCartSurviveARestartButBlockedUsersDoNot() throws Exception {
        start();
        Long disabledLater = createCashier("kash1");
        Long resetLater = createCashier("kash2");
        createCashier("kash3");
        Category category = app.getBean(CategoryRepository.class).save(new Category("Restart"));
        Product tea = app.getBean(ProductRepository.class).save(new Product("Restart Tea", "R1", "R1", category,
                new BigDecimal("5.00"), new BigDecimal("10.00"), 9, 1, true));

        Browser withCart = new Browser().signIn("kash1", PASSWORD);
        assertThat(withCart.post("/pos/cart/add/" + tea.getId(), "").statusCode()).isEqualTo(200);
        Browser passwordReset = new Browser().signIn("kash2", PASSWORD);
        Browser ownChange = new Browser().signIn("kash3", PASSWORD);
        ownChange.get("/account/password");
        ownChange.post("/account/password",
                "currentPassword=" + PASSWORD + "&newPassword=Heron-7743-cc&confirmPassword=Heron-7743-cc");

        app.close();
        assertThat(sessionFile()).exists();
        start();
        assertThat(sessionFile()).doesNotExist();
        UserAdminService admin = app.getBean(UserAdminService.class);

        assertThat(withCart.get("/pos").body()).contains("Restart Tea", "1 item<");
        assertThat(ownChange.get("/pos").statusCode()).isEqualTo(200);

        AsAdmin.run(() -> admin.setEnabled(null, disabledLater, false));
        assertThat(location(withCart.get("/pos"))).endsWith("/login?expired");
        AsAdmin.run(() -> admin.setEnabled(null, disabledLater, true));
        assertThat(location(withCart.get("/pos"))).contains("/login");

        AsAdmin.run(() -> admin.resetPassword(null, resetLater, "Osprey-1187-dd"));
        assertThat(location(passwordReset.get("/pos"))).endsWith("/login?expired");
    }

    @Test
    void damagedSessionFileOnlySignsEveryoneOut() throws Exception {
        start();
        createCashier("kash1");
        Browser old = new Browser().signIn("kash1", PASSWORD);
        app.close();
        Files.writeString(sessionFile(), "damaged");

        start();

        assertThat(location(old.get("/pos"))).contains("/login");
        assertThat(new Browser().signIn("kash1", PASSWORD).get("/pos").statusCode()).isEqualTo(200);
    }

    private Long createCashier(String username) {
        UserAdminService admin = app.getBean(UserAdminService.class);
        return AsAdmin.get(() -> admin.createUser(username, "Cashier " + username, PASSWORD, Role.CASHIER)).getId();
    }

    private static String location(HttpResponse<String> response) {
        return response.headers().firstValue("Location").orElse("");
    }

    /** One browser with its own cookies. It does not follow redirects. */
    private class Browser {

        private final HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        private String csrf = "";

        Browser signIn(String username, String password) throws Exception {
            get("/login");
            assertThat(location(post("/login", "username=" + username + "&password=" + password)))
                    .isNotEmpty().doesNotContain("/login");
            get("/pos");
            return this;
        }

        HttpResponse<String> get(String path) throws Exception {
            return send(HttpRequest.newBuilder().GET(), path);
        }

        HttpResponse<String> post(String path, String form) throws Exception {
            String body = form + "&_csrf=" + URLEncoder.encode(csrf, StandardCharsets.UTF_8);
            return send(HttpRequest.newBuilder().header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body)), path);
        }

        private HttpResponse<String> send(HttpRequest.Builder request, String path) throws Exception {
            HttpResponse<String> response = client.send(
                    request.uri(URI.create("http://127.0.0.1:" + port + path)).build(),
                    HttpResponse.BodyHandlers.ofString());
            Matcher token = CSRF.matcher(response.body());
            if (token.find()) {
                csrf = token.group(1);
            }
            return response;
        }
    }
}
