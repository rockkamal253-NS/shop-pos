package com.example.shoppos.sale;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.openqa.selenium.By;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.chromium.ChromiumNetworkConditions;
import org.openqa.selenium.interactions.Actions;
import org.openqa.selenium.logging.LogType;
import org.openqa.selenium.support.ui.Select;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The register in a real Chrome. The other tests call the server only, so they cannot see mistakes in pos.js.
 * Most tests use a slow network, because lost input shows only when the answer comes late.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "spring.datasource.url=jdbc:h2:mem:register-browser;DB_CLOSE_DELAY=-1" // own database, so nothing to clean up
})
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RegisterBrowserTest {

    private static final Duration SLOW_NETWORK = Duration.ofMillis(300);
    private static final String KETTLE = "880000000001";
    private static final String TEAPOT = "880000000002";
    private static final String MUG = "880000000003";

    @LocalServerPort
    private int port;
    @Autowired
    private UserRepository users;
    @Autowired
    private CategoryRepository categories;
    @Autowired
    private ProductRepository products;
    @Autowired
    private SaleRepository sales;
    @Autowired
    private PasswordEncoder encoder;

    private ChromeDriver browser;

    @BeforeAll
    void openBrowserAndSignIn() {
        users.save(new User("browser_cashier", encoder.encode("Falcon-5521-bb"), "Browser Cashier", Role.CASHIER));
        Category category = categories.save(new Category("Browser"));
        products.save(product("Browser Kettle", KETTLE, category));
        products.save(product("Browser Teapot", TEAPOT, category));
        products.save(product("Browser Mug", MUG, category));

        browser = new ChromeDriver(new ChromeOptions().addArguments("--headless=new", "--window-size=1300,900"));
        open("/login");
        browser.findElement(By.name("username")).sendKeys("browser_cashier");
        browser.findElement(By.name("password")).sendKeys("Falcon-5521-bb", Keys.ENTER);
        waitFor(() -> browser.getCurrentUrl().endsWith("/pos"));
    }

    @AfterAll
    void closeBrowser() {
        if (browser != null) {
            browser.quit();
        }
    }

    @BeforeEach
    void openRegisterWithAnEmptyCart() {
        setDelay(Duration.ZERO);
        open("/pos");
        if (!quantities().isEmpty()) {
            browser.findElement(By.cssSelector("[title='Clear cart']")).click();
            browser.findElement(By.id("confirm-ok")).click();
            waitFor(() -> quantities().isEmpty());
        }
    }

    @AfterEach
    void noErrorsInTheBrowserConsole() {
        assertThat(browser.manage().logs().get(LogType.BROWSER).getAll()).isEmpty();
    }

    @Test
    void fastScansAllReachTheCart() {
        setDelay(SLOW_NETWORK);

        scanBox().sendKeys(KETTLE, Keys.ENTER, TEAPOT, Keys.ENTER, MUG, Keys.ENTER, KETTLE, Keys.ENTER);

        waitFor(() -> quantities().equals(List.of("2", "1", "1")));
        assertThat(valueOf("#scan-input")).isEmpty();
    }

    @Test
    void quickTapsOnPlusAndMinusAllCount() {
        scan(KETTLE);
        setDelay(SLOW_NETWORK);

        tap("Increase quantity", 5);
        waitFor(() -> quantities().equals(List.of("6")));

        tap("Decrease quantity", 3);
        waitFor(() -> quantities().equals(List.of("3")));
    }

    @Test
    void slowlyTypedCashStaysAsTyped() throws InterruptedException {
        scan(KETTLE);
        setDelay(SLOW_NETWORK);

        typeSlowly(By.id("cashTendered"), "212.50");

        waitFor(() -> textOf("cart-finish").contains("202.50")); // the change for 10.00
        assertThat(valueOf("#cashTendered")).isEqualTo("212.50");
    }

    @Test
    void slowlyTypedDiscountStaysAsTyped() throws InterruptedException {
        scan(KETTLE);
        new Select(browser.findElement(By.name("discountType"))).selectByValue("PERCENT");
        waitFor(() -> isEnabled("[name='discountValue']"));
        setDelay(SLOW_NETWORK);

        typeSlowly(By.name("discountValue"), "15");

        waitFor(() -> textOf("cart-total").contains("8.50"));
        assertThat(valueOf("[name='discountValue']")).isEqualTo("15");
    }

    @Test
    void enterOnANameKeepsTheTextAndTheProductsFound() {
        setDelay(SLOW_NETWORK);

        scanBox().sendKeys("browser tea", Keys.ENTER);

        waitFor(() -> messageOnScreen().contains("No exact match"));
        waitFor(() -> valueOf("#scan-input").equals("browser tea"));
        assertThat(textOf("results-area")).contains("Browser Teapot").doesNotContain("Browser Mug");

        browser.switchTo().activeElement().sendKeys(MUG, Keys.ENTER); // the next scan replaces the text
        waitFor(() -> textOf("cart-lines").contains("Browser Mug"));
    }

    @Test
    void messagesDoNotCoverTheCartButtons() {
        scan(KETTLE);
        scan(TEAPOT);
        scan(MUG);

        waitFor(() -> messageOnScreen().contains("Added Browser Mug"));
        assertThat(browser.executeScript("""
                return [...document.querySelectorAll('#cart-panel button, #cart-panel input, #cart-panel select')]
                    .filter(e => {
                        const box = e.getBoundingClientRect();
                        const top = document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2);
                        return top && top.closest('#toast-container');
                    }).length""")).isEqualTo(0L);
    }

    @Test
    void scanAfterATapOnAButtonStillWorks() {
        scan(KETTLE);
        tap("Increase quantity", 1);
        waitFor(() -> quantities().equals(List.of("2")));

        browser.switchTo().activeElement().sendKeys(TEAPOT, Keys.ENTER);

        waitFor(() -> quantities().equals(List.of("2", "1")));
    }

    @Test
    void doubleClickOnCompleteMakesOneSale() {
        long before = sales.count();
        scan(KETTLE);
        browser.findElement(By.id("cashTendered")).sendKeys("20");
        waitFor(() -> isEnabled("[data-checkout]"));
        setDelay(SLOW_NETWORK);

        new Actions(browser).doubleClick(completeButton()).perform();

        waitFor(() -> browser.getCurrentUrl().contains("/receipt"));
        assertThat(sales.count()).isEqualTo(before + 1);
    }

    private static Product product(String name, String code, Category category) {
        return new Product(name, code, code, category, new BigDecimal("5.00"), new BigDecimal("10.00"), 50, 1, true);
    }

    private void open(String path) {
        browser.get("http://127.0.0.1:" + port + path);
    }

    private void setDelay(Duration delay) {
        ChromiumNetworkConditions network = new ChromiumNetworkConditions();
        network.setLatency(delay);
        network.setDownloadThroughput(-1);
        network.setUploadThroughput(-1);
        browser.setNetworkConditions(network);
    }

    private void waitFor(Supplier<Boolean> condition) {
        new WebDriverWait(browser, Duration.ofSeconds(10)).until(ignored -> condition.get());
    }

    /** Scans one product and waits until it is in the cart. */
    private void scan(String barcode) {
        int lines = quantities().size();
        scanBox().sendKeys(barcode, Keys.ENTER);
        waitFor(() -> quantities().size() == lines + 1);
    }

    private void tap(String button, int times) {
        Actions taps = new Actions(browser)
                .moveToElement(browser.findElement(By.cssSelector("[aria-label='" + button + "']")));
        for (int i = 0; i < times; i++) {
            taps.click().pause(Duration.ofMillis(60));
        }
        taps.perform();
    }

    /** Slower than the 300 ms after which the page sends what was typed so far. */
    private void typeSlowly(By field, String text) throws InterruptedException {
        browser.findElement(field).click();
        for (char key : text.toCharArray()) {
            new Actions(browser).sendKeys(String.valueOf(key)).perform();
            Thread.sleep(450);
        }
    }

    private WebElement scanBox() {
        return browser.findElement(By.id("scan-input"));
    }

    private WebElement completeButton() {
        return browser.findElement(By.cssSelector("[data-checkout]"));
    }

    /*
     * The page replaces parts of the cart all the time. Finding an element and asking for its value are two steps, and
     * the element can be gone in between. So everything below is read in one step, inside the page.
     */
    private String textOf(String id) {
        return (String) browser.executeScript("return document.getElementById(arguments[0]).innerText", id);
    }

    private String valueOf(String selector) {
        return (String) browser.executeScript("return document.querySelector(arguments[0]).value", selector);
    }

    private boolean isEnabled(String selector) {
        return (Boolean) browser.executeScript("return !document.querySelector(arguments[0]).disabled", selector);
    }

    @SuppressWarnings("unchecked")
    private List<String> quantities() {
        return (List<String>) browser.executeScript(
                "return [...document.querySelectorAll('[name=qty]')].map(field => field.value)");
    }

    /** The newest message, or an empty text when it is outside the window. */
    private String messageOnScreen() {
        return (String) browser.executeScript("""
                const message = document.querySelector('#toast-container .toast:last-child');
                if (!message) return '';
                const box = message.getBoundingClientRect();
                const inside = box.left >= 0 && box.top >= 0
                    && box.right <= innerWidth && box.bottom <= innerHeight;
                return inside ? message.textContent : '';""");
    }
}
