package com.example.shoppos.common.config;

import com.example.shoppos.audit.AuditFilterForm;
import com.example.shoppos.audit.AuditLogService;
import com.example.shoppos.dashboard.BackupStatusService;
import com.example.shoppos.dashboard.DashboardService;
import com.example.shoppos.inventory.InventoryService;
import com.example.shoppos.inventory.StockAdjustForm;
import com.example.shoppos.product.CategoryForm;
import com.example.shoppos.product.CategoryService;
import com.example.shoppos.product.ProductForm;
import com.example.shoppos.product.ProductService;
import com.example.shoppos.report.DayClosingService;
import com.example.shoppos.report.ProfitReportService;
import com.example.shoppos.sale.SaleReturnForm;
import com.example.shoppos.sale.SaleReturnService;
import com.example.shoppos.sale.SaleService;
import com.example.shoppos.user.LoginCodeService;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.UserAdminService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.stereotype.Service;
import org.springframework.test.context.ActiveProfiles;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The services refuse a cashier themselves, also when a page is added and its address rule is forgotten. */
@SpringBootTest
@ActiveProfiles("test")
class AdminLockTest {

    /** Used at the register, at sign-in or by every page, so they cannot be admin only. */
    private static final Set<String> OPEN_SERVICES = Set.of("AccountService", "AppUserDetailsService", "AuditService",
            "BusinessDays", "CartService", "CurrentUserService", "FormatService", "LoginAttemptService", "UserSessionService");
    private static final Set<String> OPEN_METHODS = Set.of("InventoryService.record", "SaleService.completeSale",
            "SaleService.findCompleted", "SaleService.get");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private ProductService products;
    @Autowired
    private CategoryService categories;
    @Autowired
    private InventoryService inventory;
    @Autowired
    private UserAdminService users;
    @Autowired
    private LoginCodeService loginCodes;
    @Autowired
    private DashboardService dashboard;
    @Autowired
    private BackupStatusService backups;
    @Autowired
    private ProfitReportService profit;
    @Autowired
    private DayClosingService closing;
    @Autowired
    private AuditLogService auditLog;
    @Autowired
    private SaleService sales;
    @Autowired
    private SaleReturnService returns;

    private Map<String, ThrowingCallable> adminActions() {
        Map<String, ThrowingCallable> actions = new LinkedHashMap<>();
        actions.put("create product", () -> products.create(new ProductForm(), null));
        actions.put("update product", () -> products.update(-1L, new ProductForm()));
        actions.put("delete product", () -> products.delete(-1L));
        actions.put("read product with cost price", () -> products.get(-1L));
        actions.put("create category", () -> categories.create(new CategoryForm()));
        actions.put("update category", () -> categories.update(-1L, new CategoryForm()));
        actions.put("delete category", () -> categories.delete(-1L));
        actions.put("adjust stock", () -> inventory.adjust(new StockAdjustForm(), null));
        actions.put("stock history", () -> inventory.movements(-1L, 0));
        actions.put("list users", () -> users.listUsers());
        actions.put("create user", () -> users.createUser("locktest", "Lock", "x", Role.ADMIN));
        actions.put("reset password", () -> users.resetPassword(null, -1L, "x"));
        actions.put("disable user", () -> users.setEnabled(null, -1L, false));
        actions.put("login code status", () -> loginCodes.status(-1L));
        actions.put("users with a login code", () -> loginCodes.usersWithCode());
        actions.put("login code off", () -> loginCodes.turnOffFor(null, -1L));
        actions.put("dashboard", () -> dashboard.stats());
        actions.put("backup status", () -> backups.status());
        actions.put("profit report", () -> profit.report(null, null));
        actions.put("day summary", () -> closing.day(null));
        actions.put("close day", () -> closing.close(null, BigDecimal.ZERO, BigDecimal.ZERO, null));
        actions.put("audit log", () -> auditLog.search(new AuditFilterForm(), 0));
        actions.put("sales list", () -> sales.search(null, null, null, 0));
        actions.put("void sale", () -> sales.voidSale(-1L, null, "x"));
        actions.put("day of a sale closed", () -> sales.isDayClosed(null));
        actions.put("return items", () -> returns.returnItems(-1L, new SaleReturnForm(), null));
        return actions;
    }

    @Test
    @WithMockUser(roles = "CASHIER")
    void cashierIsRefusedByEveryAdminAction() {
        adminActions().forEach((name, action) -> assertThatThrownBy(action).as(name)
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    @WithAnonymousUser
    void visitorIsRefusedByEveryAdminAction() {
        adminActions().forEach((name, action) -> assertThatThrownBy(action).as(name)
                .isInstanceOf(AccessDeniedException.class));
    }

    @Test
    void codeWithoutASignedInUserIsRefused() {
        adminActions().forEach((name, action) -> assertThatThrownBy(action).as(name)
                .isInstanceOf(AuthenticationException.class));
    }

    @Test
    @WithMockUser(roles = "CASHIER")
    void cashierCanStillSearchProducts() {
        assertThatCode(() -> products.search(null, 0)).doesNotThrowAnyException();
    }

    /** A new service method has to choose: lock it with @PreAuthorize, or add it to the open lists above. */
    @Test
    void everyServiceMethodIsLockedOrListedAsOpen() {
        Set<String> checked = new TreeSet<>();
        Set<String> forgotten = new TreeSet<>();
        for (Object bean : context.getBeansWithAnnotation(Service.class).values()) {
            Class<?> type = AopUtils.getTargetClass(bean);
            if (!type.getName().startsWith("com.example.shoppos.")) {
                continue;
            }
            checked.add(type.getSimpleName());
            boolean classLocked = AnnotatedElementUtils.hasAnnotation(type, PreAuthorize.class);
            for (Method method : type.getDeclaredMethods()) {
                String name = type.getSimpleName() + "." + method.getName();
                if (Modifier.isPublic(method.getModifiers()) && !method.isSynthetic() && !classLocked
                        && !AnnotatedElementUtils.hasAnnotation(method, PreAuthorize.class)
                        && !OPEN_SERVICES.contains(type.getSimpleName()) && !OPEN_METHODS.contains(name)) {
                    forgotten.add(name);
                }
            }
        }
        // Proves that the search really found the services.
        assertThat(checked).contains("ProductService", "UserAdminService", "SaleService").containsAll(OPEN_SERVICES);
        assertThat(forgotten).as("Service methods without @PreAuthorize").isEmpty();
    }
}
