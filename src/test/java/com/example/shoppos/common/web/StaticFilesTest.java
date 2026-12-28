package com.example.shoppos.common.web;

import com.example.shoppos.common.config.StaticLinkFilter;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.servlet.resource.ResourceUrlEncodingFilter;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Uses a real server and HTTP client, because MockMvc does not compress. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class StaticFilesTest {

    private static final String PASSWORD = "KnownPassword123";
    private static final String HASH = "-[0-9a-f]{32}";
    private static final String ONE_YEAR = "max-age=31536000";
    private static final String CSS_LINK = "href=\"(/css/app" + HASH + "\\.css)\"";

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    private final HttpClient client = HttpClient.newBuilder()
            .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
    private User cashier;

    @AfterEach
    void deleteCashier() {
        if (cashier != null) {
            users.deleteById(cashier.getId());
        }
    }

    @Test
    void loginPageLinksToTheCssWithAHashAndIsNeverKept() throws Exception {
        HttpResponse<byte[]> page = get("/login");

        assertThat(text(page)).containsPattern(CSS_LINK);
        assertThat(header(page, "Cache-Control")).contains("no-store");
    }

    @Test
    void cssAndItsFontAreKeptForAYearWithoutALogin() throws Exception {
        HttpResponse<byte[]> css = get(find(CSS_LINK, text(get("/login"))));
        assertKeptForAYear(css);

        String font = find("url\\([\"']?([^)\"']*/fonts/[^)\"']+)", text(css));
        assertThat(font).containsPattern("InterVariable" + HASH + "\\.woff2");
        assertKeptForAYear(get(URI.create("/css/app.css").resolve(font).toString()));
    }

    /** A blocked icon would be remembered as the page to open after the login. */
    @Test
    void iconIsPublicSoTheLoginStillOpensTheHomePage() throws Exception {
        assertKeptForAYear(get(find("href=\"(/favicon" + HASH + "\\.svg)\"", text(get("/login")))));

        assertThat(signIn()).endsWith("/").doesNotContain("favicon");
    }

    @Test
    void scriptsOnThePosAreKeptForAYear() throws Exception {
        signIn();
        String pos = text(get("/pos"));

        assertKeptForAYear(get(find("src=\"(/js/app" + HASH + "\\.js)\"", pos)));
        assertKeptForAYear(get(find("src=\"(/vendor/htmx\\.min" + HASH + "\\.js)\"", pos)));
    }

    @Test
    void publicFilesAreCompressedButPagesAreNot() throws Exception {
        HttpResponse<byte[]> css = getCompressed("/css/app.css");
        assertThat(header(css, "Content-Encoding")).isEqualTo("gzip");
        assertThat(css.body().length).isLessThan(10_000);

        assertThat(header(getCompressed("/login"), "Content-Encoding")).isEmpty();
        signIn();
        assertThat(header(getCompressed("/products"), "Content-Encoding")).isEmpty();
    }

    @Test
    void wrongHashIsNotFoundAndNotKept() throws Exception {
        HttpResponse<byte[]> response = get("/css/app-00000000000000000000000000000000.css");

        assertThat(response.statusCode()).isNotEqualTo(200);
        assertThat(header(response, "Cache-Control")).doesNotContain(ONE_YEAR);
    }

    @Test
    void pagesOfASignedInUserAreNeverKept() throws Exception {
        signIn();
        HttpResponse<byte[]> page = get("/products");

        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(header(page, "Cache-Control")).contains("no-store");
    }

    @Test
    void ownLinkFilterReplacesTheSlowOneFromSpring() {
        assertThat(context.getBeansOfType(ResourceUrlEncodingFilter.class).values())
                .singleElement().isInstanceOf(StaticLinkFilter.class);
    }

    /** Returns the address the browser is sent to after the login. */
    private String signIn() throws Exception {
        String username = "static_" + UUID.randomUUID().toString().substring(0, 8);
        cashier = users.save(new User(username, encoder.encode(PASSWORD), "Static Cashier", Role.CASHIER));
        String csrf = find("name=\"_csrf\"[^>]*?value=\"([^\"]+)\"", text(get("/login")));
        String form = "username=" + username + "&password=" + PASSWORD
                + "&_csrf=" + URLEncoder.encode(csrf, StandardCharsets.UTF_8);
        HttpResponse<byte[]> response = send(request("/login")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)));
        String next = header(response, "Location");
        assertThat(next).isNotEmpty().doesNotContain("/login");
        return next;
    }

    private static void assertKeptForAYear(HttpResponse<byte[]> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(header(response, "Cache-Control")).contains(ONE_YEAR).doesNotContain("no-store");
    }

    private HttpResponse<byte[]> get(String path) throws Exception {
        return send(request(path));
    }

    private HttpResponse<byte[]> getCompressed(String path) throws Exception {
        return send(request(path).header("Accept-Encoding", "gzip"));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String text(HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    private static String header(HttpResponse<byte[]> response, String name) {
        return response.headers().firstValue(name).orElse("");
    }

    private static String find(String pattern, String text) {
        Matcher matcher = Pattern.compile(pattern).matcher(text);
        assertThat(matcher.find()).as("found: " + pattern).isTrue();
        return matcher.group(1);
    }
}
