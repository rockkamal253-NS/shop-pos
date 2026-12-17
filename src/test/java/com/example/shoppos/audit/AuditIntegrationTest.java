package com.example.shoppos.audit;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.inventory.InventoryService;
import com.example.shoppos.inventory.MovementType;
import com.example.shoppos.inventory.StockAdjustForm;
import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductForm;
import com.example.shoppos.product.ProductService;
import com.example.shoppos.sale.Cart;
import com.example.shoppos.sale.PaymentMethod;
import com.example.shoppos.sale.Sale;
import com.example.shoppos.sale.SaleService;
import com.example.shoppos.user.AccountService;
import com.example.shoppos.user.PasswordChangeForm;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.validation.BeanPropertyBindingResult;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuditIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @MockitoSpyBean
    private AuditRepository auditRepository;

    @Autowired
    private AuditService auditService;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AccountService accountService;

    @Autowired
    private ProductService productService;

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private SaleService saleService;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recordsUserAdminActionsAndPasswordChangeWithoutLeakingSecrets() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String adminSecret = "AdminSecret99!" + suffix;
        User admin = userRepository.save(new User(
                "auditadmin_" + suffix, passwordEncoder.encode(adminSecret), "Audit Admin", Role.ADMIN));
        UserPrincipal adminPrincipal = new UserPrincipal(admin);

        String newUserName = "auditcash_" + suffix;
        String initialPass = "InitCashPass1!" + suffix;
        String resetPass = "ResetCashPass2!" + suffix;
        String selfNewPass = "SelfNewPass3!" + suffix;

        mvc.perform(post("/admin/users")
                        .with(user(adminPrincipal))
                        .with(csrf())
                        .param("username", newUserName)
                        .param("displayName", "Audit Cashier")
                        .param("password", initialPass)
                        .param("confirmPassword", initialPass)
                        .param("role", "CASHIER"))
                .andExpect(status().is3xxRedirection());

        User created = userRepository.findByUsername(newUserName).orElseThrow();

        mvc.perform(post("/admin/users/" + created.getId() + "/password")
                        .with(user(adminPrincipal))
                        .with(csrf())
                        .param("newPassword", resetPass)
                        .param("confirmPassword", resetPass))
                .andExpect(status().is3xxRedirection());

        mvc.perform(post("/admin/users/" + created.getId() + "/enabled")
                        .with(user(adminPrincipal))
                        .with(csrf())
                        .param("enabled", "false"))
                .andExpect(status().is3xxRedirection());

        mvc.perform(post("/admin/users/" + created.getId() + "/enabled")
                        .with(user(adminPrincipal))
                        .with(csrf())
                        .param("enabled", "true"))
                .andExpect(status().is3xxRedirection());

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(adminPrincipal, null, adminPrincipal.getAuthorities()));
        PasswordChangeForm changeForm = new PasswordChangeForm(adminSecret, selfNewPass, selfNewPass);
        boolean changed = accountService.changePassword(admin, changeForm, new BeanPropertyBindingResult(changeForm, "form"));
        assertThat(changed).isTrue();

        List<AuditEntry> entries = auditRepository.findAll();
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.USER_CREATED
                && e.getActorUsername().equals(admin.getUsername())
                && e.getTargetId().equals(created.getId())
                && e.getTargetLabel().equals(newUserName)
                && "role=CASHIER".equals(e.getDetails()));
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.USER_PASSWORD_RESET
                && e.getTargetId().equals(created.getId()));
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.USER_DISABLED
                && e.getTargetId().equals(created.getId()));
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.USER_ENABLED
                && e.getTargetId().equals(created.getId()));
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.PASSWORD_CHANGED
                && e.getActorUsername().equals(admin.getUsername())
                && e.getTargetId().equals(admin.getId()));

        for (AuditEntry e : entries) {
            for (String secret : List.of(adminSecret, initialPass, resetPass, selfNewPass)) {
                assertThat(e.getActorUsername()).doesNotContain(secret);
                if (e.getTargetLabel() != null) {
                    assertThat(e.getTargetLabel()).doesNotContain(secret);
                }
                if (e.getDetails() != null) {
                    assertThat(e.getDetails()).doesNotContain(secret);
                }
            }
        }
    }

    @Test
    void recordsLoginSuccessFailureAndLimitReachedWithoutSecrets() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String username = "logintest_" + suffix;
        String password = "ValidLoginPass1!" + suffix;
        String wrongPassword = "WrongSecretPass9!" + suffix;
        userRepository.save(new User(username, passwordEncoder.encode(password), "Login Test", Role.CASHIER));

        for (int i = 0; i < 5; i++) {
            mvc.perform(formLogin("/login").user(username).password(wrongPassword))
                    .andExpect(status().is3xxRedirection());
        }

        // Wait or test success on a second user
        String okUser = "loginok_" + suffix;
        userRepository.save(new User(okUser, passwordEncoder.encode(password), "Login OK", Role.CASHIER));
        mvc.perform(formLogin("/login").user(okUser).password(password))
                .andExpect(status().is3xxRedirection());

        List<AuditEntry> entries = auditRepository.findAll();
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.LOGIN_FAILED
                && e.getActorUsername().equals(username));
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.LOGIN_LIMIT_REACHED
                && e.getActorUsername().equals(username));
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.LOGIN_SUCCESS
                && e.getActorUsername().equals(okUser));

        for (AuditEntry e : entries) {
            assertThat(e.getActorUsername()).doesNotContain(wrongPassword).doesNotContain(password);
            if (e.getDetails() != null) {
                assertThat(e.getDetails()).doesNotContain(wrongPassword).doesNotContain(password);
            }
        }
    }

    @Test
    void recordsProductStockAndSaleVoidAndRollsBackOnFailure() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        User admin = userRepository.save(new User(
                "prodadmin_" + suffix, passwordEncoder.encode("ProdAdmin123!"), "Prod Admin", Role.ADMIN));
        UserPrincipal principal = new UserPrincipal(admin);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));

        Category cat = categoryRepository.save(new Category("Cat_" + suffix));

        ProductForm createForm = new ProductForm();
        createForm.setName("Widget_" + suffix);
        createForm.setSku("SKU-" + suffix);
        createForm.setBarcode("BC-" + suffix);
        createForm.setCategoryId(cat.getId());
        createForm.setCostPrice(new BigDecimal("5.00"));
        createForm.setSellPrice(new BigDecimal("10.00"));
        createForm.setStockQuantity(10);
        createForm.setLowStockThreshold(2);
        createForm.setActive(true);

        Product created = productService.create(createForm, admin);

        // No-op update -> should NOT write PRODUCT_UPDATED
        ProductForm noopForm = toForm(created);
        productService.update(created.getId(), noopForm);
        long updatedCountBefore = auditRepository.findAll().stream()
                .filter(e -> e.getAction() == AuditAction.PRODUCT_UPDATED && created.getId().equals(e.getTargetId()))
                .count();
        assertThat(updatedCountBefore).isZero();

        // Price change update -> writes PRODUCT_UPDATED with sellPrice diff
        ProductForm priceForm = toForm(productService.get(created.getId()));
        priceForm.setSellPrice(new BigDecimal("12.00"));
        productService.update(created.getId(), priceForm);

        // Stock adjustment
        StockAdjustForm adjustForm = new StockAdjustForm();
        adjustForm.setProductId(created.getId());
        adjustForm.setType(MovementType.DAMAGE);
        adjustForm.setQuantity(2);
        adjustForm.setNote("Broken box");
        inventoryService.adjust(adjustForm, admin);

        // Complete sale then void it
        Cart cart = new Cart();
        cart.getItems().put(created.getId(), 1);
        cart.setPaymentMethod(PaymentMethod.CARD);
        Sale sale = saleService.completeSale(cart, admin);
        saleService.voidSale(sale.getId(), admin, "Customer changed mind");

        // Rollback test 1: voiding an already voided sale leaves no second SALE_VOIDED row
        assertThatThrownBy(() -> saleService.voidSale(sale.getId(), admin, "Customer changed mind"))
                .isInstanceOf(BusinessRuleException.class);
        long voidCount = auditRepository.findAll().stream()
                .filter(e -> e.getAction() == AuditAction.SALE_VOIDED && sale.getId().equals(e.getTargetId()))
                .count();
        assertThat(voidCount).isEqualTo(1);

        // Rollback test 2: deleting a product with sales leaves no PRODUCT_DELETED row
        assertThatThrownBy(() -> productService.delete(created.getId()))
                .isInstanceOf(BusinessRuleException.class);
        long deleteFailCount = auditRepository.findAll().stream()
                .filter(e -> e.getAction() == AuditAction.PRODUCT_DELETED && created.getId().equals(e.getTargetId()))
                .count();
        assertThat(deleteFailCount).isZero();

        // Deleting a fresh product without sales/movements succeeds and records PRODUCT_DELETED
        ProductForm deletableForm = new ProductForm();
        deletableForm.setName("Temp_" + suffix);
        deletableForm.setSku("TMP-" + suffix);
        deletableForm.setBarcode("TBC-" + suffix);
        deletableForm.setCategoryId(cat.getId());
        deletableForm.setCostPrice(new BigDecimal("1.00"));
        deletableForm.setSellPrice(new BigDecimal("2.00"));
        deletableForm.setStockQuantity(0);
        deletableForm.setLowStockThreshold(1);
        deletableForm.setActive(true);
        Product deletable = productService.create(deletableForm, admin);
        productService.delete(deletable.getId());

        List<AuditEntry> entries = auditRepository.findAll();
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.PRODUCT_CREATED
                && created.getId().equals(e.getTargetId())
                && created.getName().equals(e.getTargetLabel()));
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.PRODUCT_UPDATED
                && created.getId().equals(e.getTargetId())
                && e.getDetails() != null
                && e.getDetails().contains("sellPrice 10.00 -> 12.00"));
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.STOCK_ADJUSTED
                && created.getId().equals(e.getTargetId())
                && "type=DAMAGE delta=-2 newStock=8 note=Broken box".equals(e.getDetails()));
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.SALE_VOIDED
                && sale.getId().equals(e.getTargetId())
                && ("Sale #" + sale.getId()).equals(e.getTargetLabel())
                && "total=12.00 items=1 reason=Customer changed mind".equals(e.getDetails()));
        assertThat(entries).anyMatch(e -> e.getAction() == AuditAction.PRODUCT_DELETED
                && deletable.getId().equals(e.getTargetId()));
    }

    @Test
    void recordLoginSwallowsRollbackOnlyFailureAndRecovers() {
        String actor = "rollback_user_" + UUID.randomUUID().toString().substring(0, 6);
        Logger logger = (Logger) LoggerFactory.getLogger(AuditService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            doAnswer(inv -> {
                EntityManagerHolder holder = (EntityManagerHolder) TransactionSynchronizationManager.getResource(entityManagerFactory);
                holder.getEntityManager().getTransaction().setRollbackOnly();
                return inv.getArgument(0);
            }).when(auditRepository).save(any());

            assertThatCode(() -> auditService.recordLogin(AuditAction.LOGIN_FAILED, actor))
                    .doesNotThrowAnyException();

            assertThat(appender.list).anyMatch(e -> e.getLevel() == Level.ERROR);
            assertThat(auditRepository.findAll())
                    .noneMatch(e -> e.getActorUsername().equals(actor));

            reset(auditRepository);
            auditService.recordLogin(AuditAction.LOGIN_SUCCESS, actor);
            assertThat(auditRepository.findAll())
                    .anyMatch(e -> e.getAction() == AuditAction.LOGIN_SUCCESS
                            && e.getActorUsername().equals(actor));
        } finally {
            reset(auditRepository);
            logger.detachAppender(appender);
        }
    }

    private static ProductForm toForm(Product p) {
        ProductForm form = new ProductForm();
        form.setId(p.getId());
        form.setVersion(p.getVersion());
        form.setName(p.getName());
        form.setSku(p.getSku());
        form.setBarcode(p.getBarcode());
        form.setCategoryId(p.getCategory().getId());
        form.setCostPrice(p.getCostPrice());
        form.setSellPrice(p.getSellPrice());
        form.setStockQuantity(p.getStockQuantity());
        form.setLowStockThreshold(p.getLowStockThreshold());
        form.setActive(p.isActive());
        return form;
    }
}
