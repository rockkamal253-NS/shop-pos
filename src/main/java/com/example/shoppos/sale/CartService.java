package com.example.shoppos.sale;

import com.example.shoppos.audit.AuditAction;
import com.example.shoppos.audit.AuditService;
import com.example.shoppos.common.SignedInUser;
import com.example.shoppos.common.format.FormatService;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductRepository;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Session cart operations and the computed view used by the POS screen. */
@Service
public class CartService {

    public static final String SESSION_KEY = "posCart";
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999.99");
    private static final int MAX_RESULTS = 24;
    private static final int MAX_QUERY_LENGTH = 100;

    private final ProductRepository products;
    private final AuditService auditService;
    private final int maxDiscountPercent;

    public CartService(ProductRepository products, AuditService auditService,
                       @Value("${app.max-cashier-discount-percent:20}") int maxDiscountPercent) {
        this.products = products;
        this.auditService = auditService;
        this.maxDiscountPercent = maxDiscountPercent;
    }

    public Cart getCart(HttpSession session) {
        Cart cart = (Cart) session.getAttribute(SESSION_KEY);
        if (cart == null) {
            cart = new Cart();
            session.setAttribute(SESSION_KEY, cart);
        }
        return cart;
    }

    /** Starts a new cart after a finished sale. */
    public void clear(HttpSession session) {
        session.removeAttribute(SESSION_KEY);
    }

    /** The cashier empties the cart without a sale. */
    public void discard(HttpSession session) {
        Cart cart = getCart(session);
        if (!cart.isEmpty()) {
            auditService.record(AuditAction.CART_CLEARED, null, null, null, describe(cart));
        }
        clear(session);
    }

    void recordAbandoned(Cart cart, SignedInUser user) {
        if (!cart.isEmpty()) {
            auditService.recordFor(user, AuditAction.CART_ABANDONED, describe(cart));
        }
    }

    private String describe(Cart cart) {
        Map<Long, Product> inCart = productsIn(cart);
        int units = 0;
        BigDecimal value = BigDecimal.ZERO;
        List<String> lines = new ArrayList<>();
        for (Map.Entry<Long, Integer> entry : cart.getItems().entrySet()) {
            Product product = inCart.get(entry.getKey());
            units += entry.getValue();
            if (product != null) {
                value = value.add(SalePricing.lineTotal(product.getSellPrice(), entry.getValue()));
            }
            lines.add((product != null ? product.getName() : "deleted product " + entry.getKey()) + " x" + entry.getValue());
        }
        return "units=" + units + " value=" + value.toPlainString() + ": " + String.join(", ", lines);
    }

    private Map<Long, Product> productsIn(Cart cart) {
        return products.findAllById(cart.getItems().keySet()).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
    }

    private static String normalizeQuery(String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String trimmed = query.trim();
        return trimmed.length() > MAX_QUERY_LENGTH ? trimmed.substring(0, MAX_QUERY_LENGTH) : trimmed;
    }

    /** Product grid for the register: active products by name, limited to a page. */
    @Transactional(readOnly = true)
    public List<Product> searchResults(String query) {
        String q = normalizeQuery(query);
        return products.search(q, true, PageRequest.of(0, MAX_RESULTS, Sort.by(Sort.Direction.ASC, "name"))).getContent();
    }

    @Transactional(readOnly = true)
    public Optional<Product> findByBarcodeOrSku(String term) {
        String t = normalizeQuery(term);
        if (t == null) {
            return Optional.empty();
        }
        return products.findByBarcode(t).or(() -> products.findBySkuIgnoreCase(t));
    }

    /** Adds one unit; returns a human message for the toast. Caps at available stock. */
    @Transactional(readOnly = true)
    public String add(HttpSession session, Long productId) {
        Product product = products.findById(productId)
                .orElseThrow(() -> new BusinessRuleException("Product not found."));
        if (!product.isActive()) {
            throw new BusinessRuleException("\"" + FormatService.isolate(product.getName()) + "\" is inactive.");
        }
        if (product.isOutOfStock()) {
            throw new BusinessRuleException("\"" + FormatService.isolate(product.getName()) + "\" is out of stock.");
        }
        Cart cart = getCart(session);
        int current = cart.getItems().getOrDefault(productId, 0);
        if (current >= product.getStockQuantity()) {
            throw new BusinessRuleException("Only " + product.getStockQuantity() + " in stock — cart quantity not increased.");
        }
        cart.getItems().put(productId, current + 1);
        return "Added " + FormatService.isolate(product.getName());
    }

    /** Sets an absolute quantity (0 removes). Caps at available stock. Returns a message or null. */
    public String setQuantity(HttpSession session, Long productId, int requestedQty) {
        Cart cart = getCart(session);
        if (!cart.getItems().containsKey(productId)) {
            return null;
        }
        Product product = products.findById(productId).orElse(null);
        if (requestedQty <= 0) {
            changeQuantity(cart, productId, product, 0, "");
            return "Item removed.";
        }
        if (product != null && product.getStockQuantity() <= 0) {
            changeQuantity(cart, productId, product, 0, " reason=stock");
            return "\"" + FormatService.isolate(product.getName()) + "\" is out of stock and was removed.";
        }
        if (product != null && requestedQty > product.getStockQuantity()) {
            changeQuantity(cart, productId, product, product.getStockQuantity(), " reason=stock");
            return "Only " + product.getStockQuantity() + " in stock.";
        }
        changeQuantity(cart, productId, product, requestedQty, "");
        return null;
    }

    public void remove(HttpSession session, Long productId) {
        setQuantity(session, productId, 0);
    }

    /**
     * Fewer units than before are recorded first, so nothing leaves the cart without a row in the audit log.
     * The row is saved at once: the methods that call this must not have a transaction around them.
     */
    private void changeQuantity(Cart cart, Long productId, Product product, int quantity, String reason) {
        int before = cart.getItems().getOrDefault(productId, 0);
        if (quantity < before) {
            String value = product == null ? "unknown"
                    : SalePricing.lineTotal(product.getSellPrice(), before - quantity).toPlainString();
            auditService.record(AuditAction.CART_ITEM_REMOVED, "PRODUCT", productId,
                    product != null ? product.getName() : null,
                    "quantity=" + before + " -> " + quantity + " value=" + value + reason);
        }
        if (quantity > 0) {
            cart.getItems().put(productId, quantity);
        } else {
            cart.getItems().remove(productId);
        }
    }

    public void setDiscount(HttpSession session, DiscountType type, BigDecimal value, boolean admin) {
        Cart cart = getCart(session);
        DiscountType newType = type == null ? DiscountType.NONE : type;
        BigDecimal v = value == null ? BigDecimal.ZERO : value;
        if (v.signum() < 0) {
            throw new BusinessRuleException("Discount cannot be negative.");
        }
        if (newType == DiscountType.AMOUNT) {
            if (v.compareTo(MAX_AMOUNT) > 0) {
                throw new BusinessRuleException("Amount is too large.");
            }
            if (!admin && !cart.getItems().isEmpty()) {
                BigDecimal subtotal = computeSubtotal(cart);
                if (subtotal.compareTo(BigDecimal.ZERO) > 0
                        && v.compareTo(SalePricing.maxCashierDiscount(subtotal, maxDiscountPercent)) > 0) {
                    throw new BusinessRuleException("Discounts above " + maxDiscountPercent + "% need an admin.");
                }
            }
        }
        if (newType == DiscountType.PERCENT) {
            if (v.compareTo(new BigDecimal("100")) > 0) {
                throw new BusinessRuleException("Percentage discount cannot exceed 100%.");
            }
            if (!admin && v.compareTo(BigDecimal.valueOf(maxDiscountPercent)) > 0) {
                throw new BusinessRuleException("Discounts above " + maxDiscountPercent + "% need an admin.");
            }
        }
        cart.setDiscountType(newType);
        cart.setDiscountValue(v.setScale(2, RoundingMode.HALF_UP));
    }

    private BigDecimal computeSubtotal(Cart cart) {
        if (cart.getItems().isEmpty()) {
            return BigDecimal.ZERO;
        }
        Map<Long, Product> productMap = productsIn(cart);
        BigDecimal subtotal = BigDecimal.ZERO;
        for (Map.Entry<Long, Integer> entry : cart.getItems().entrySet()) {
            Product product = productMap.get(entry.getKey());
            if (product != null) {
                subtotal = subtotal.add(SalePricing.lineTotal(product.getSellPrice(), entry.getValue()));
            }
        }
        return subtotal;
    }

    /** Backwards-compatible overload: assumes non-admin (cashier). */
    public void setDiscount(HttpSession session, DiscountType type, BigDecimal value) {
        setDiscount(session, type, value, false);
    }

    public void setPaymentMethod(HttpSession session, PaymentMethod method) {
        Cart cart = getCart(session);
        cart.setPaymentMethod(method == null ? PaymentMethod.CASH : method);
        if (cart.getPaymentMethod() == PaymentMethod.CARD) {
            cart.setCashTendered(null);
        }
    }

    public void setCashTendered(HttpSession session, BigDecimal amount) {
        BigDecimal v = amount == null ? null : amount.setScale(2, RoundingMode.HALF_UP);
        if (v != null) {
            if (v.signum() < 0) {
                throw new BusinessRuleException("Cash tendered cannot be negative.");
            }
            if (v.compareTo(MAX_AMOUNT) > 0) {
                throw new BusinessRuleException("Amount is too large.");
            }
        }
        getCart(session).setCashTendered(v);
    }

    /** Loads products for the cart and computes all totals. Read-only. */
    @Transactional(readOnly = true)
    public CartView view(HttpSession session) {
        Cart cart = getCart(session);
        List<CartLine> lines = new ArrayList<>();
        BigDecimal subtotal = BigDecimal.ZERO;

        Map<Long, Product> productMap = cart.isEmpty() ? Map.of() : productsIn(cart);

        for (Map.Entry<Long, Integer> entry : cart.getItems().entrySet()) {
            Product product = productMap.get(entry.getKey());
            if (product == null) {
                continue; // product was deleted while in cart — skip it
            }
            int qty = entry.getValue();
            BigDecimal lineTotal = SalePricing.lineTotal(product.getSellPrice(), qty);
            lines.add(new CartLine(product, qty, product.getSellPrice(), lineTotal));
            subtotal = subtotal.add(lineTotal);
        }

        SalePricing.Totals totals = SalePricing.compute(subtotal, cart.getDiscountType(),
                cart.getDiscountValue(), cart.getPaymentMethod() == PaymentMethod.CASH ? cart.getCashTendered() : null);

        return new CartView(lines, totals.subtotal(), cart.getDiscountType(), cart.getDiscountValue(),
                totals.discountAmount(), totals.total(), cart.getPaymentMethod(), cart.getCashTendered(),
                totals.changeDue());
    }

    public record CartLine(Product product, int quantity, BigDecimal unitPrice, BigDecimal lineTotal) {
    }

    public record CartView(List<CartLine> lines,
                           BigDecimal subtotal,
                           DiscountType discountType,
                           BigDecimal discountValue,
                           BigDecimal discountAmount,
                           BigDecimal total,
                           PaymentMethod paymentMethod,
                           BigDecimal cashTendered,
                           BigDecimal changeDue) {
    }
}
