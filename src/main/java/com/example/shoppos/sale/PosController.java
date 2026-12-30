package com.example.shoppos.sale;

import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.common.web.Toasts;
import com.example.shoppos.product.Product;
import com.example.shoppos.user.CurrentUserService;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.WebUtils;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * The register (POS). All interactions are HTMX partial swaps against the
 * session-backed cart; the page itself is rendered once by {@link #register}.
 */
@Controller
@RequestMapping("/pos")
public class PosController {

    private final CartService carts;
    private final SaleService sales;
    private final CurrentUserService currentUser;

    public PosController(CartService carts, SaleService sales, CurrentUserService currentUser) {
        this.carts = carts;
        this.sales = sales;
        this.currentUser = currentUser;
    }

    private <T> T withCartLock(HttpSession session, Supplier<T> body) {
        synchronized (WebUtils.getSessionMutex(session)) {
            return body.get();
        }
    }

    @GetMapping
    public String register(HttpSession session, Model model) {
        return withCartLock(session, () -> {
            fillModel(model, session);
            model.addAttribute("results", carts.searchResults(""));
            return "pos/pos";
        });
    }

    @GetMapping("/search")
    public String search(@RequestParam(required = false) String q, Model model) {
        model.addAttribute("results", carts.searchResults(q));
        model.addAttribute("q", q);
        return "pos/fragments :: results";
    }

    /** Enter key on the scan box: exact barcode/SKU match goes straight to the cart. */
    @PostMapping("/scan")
    public String scan(@RequestParam(required = false) String q,
                       HttpSession session,
                       Model model,
                       HttpServletResponse response) {
        return withCartLock(session, () -> {
            String term = q == null ? "" : q.trim();
            String unmatched = null;
            if (!term.isEmpty()) {
                Optional<Product> exact = carts.findByBarcodeOrSku(term);
                if (exact.isPresent()) {
                    try {
                        String message = carts.add(session, exact.get().getId());
                        Toasts.send(response, message, "info");
                    } catch (BusinessRuleException e) {
                        Toasts.send(response, e.getMessage(), "error");
                    }
                } else {
                    Toasts.send(response, "No exact match for \"" + term + "\" — use the search below.", "error");
                    unmatched = term;
                }
            }
            fillModel(model, session);
            // After a match the full product grid stays visible; without one the text is a normal search.
            model.addAttribute("results", carts.searchResults(unmatched));
            model.addAttribute("q", unmatched);
            return "pos/fragments :: scan";
        });
    }

    @PostMapping("/cart/add/{id}")
    public String addToCart(@PathVariable Long id, HttpSession session, Model model, HttpServletResponse response) {
        return withCartLock(session, () -> {
            try {
                String message = carts.add(session, id);
                Toasts.send(response, message, "info");
            } catch (BusinessRuleException e) {
                Toasts.send(response, e.getMessage(), "error");
            }
            fillModel(model, session);
            return "pos/fragments :: cartInner";
        });
    }

    @PostMapping("/cart/qty/{id}")
    public String setQty(@PathVariable Long id,
                         @RequestParam(defaultValue = "1") int qty,
                         HttpSession session,
                         Model model,
                         HttpServletResponse response) {
        return withCartLock(session, () -> {
            String message = carts.setQuantity(session, id, qty);
            if (message != null) {
                Toasts.send(response, message, "info");
            }
            fillModel(model, session);
            return "pos/fragments :: cartInner";
        });
    }

    @PostMapping("/cart/increase/{id}")
    public String increaseQty(@PathVariable Long id, HttpSession session, Model model, HttpServletResponse response) {
        return changeQty(id, 1, session, model, response);
    }

    @PostMapping("/cart/decrease/{id}")
    public String decreaseQty(@PathVariable Long id, HttpSession session, Model model, HttpServletResponse response) {
        return changeQty(id, -1, session, model, response);
    }

    /** Counts from the cart, not from the page, so quick taps on an old page all count. */
    private String changeQty(Long id, int change, HttpSession session, Model model, HttpServletResponse response) {
        return withCartLock(session, () -> {
            int inCart = carts.getCart(session).getItems().getOrDefault(id, 0);
            return setQty(id, inCart + change, session, model, response);
        });
    }

    @PostMapping("/cart/remove/{id}")
    public String removeFromCart(@PathVariable Long id, HttpSession session, Model model) {
        return withCartLock(session, () -> {
            carts.remove(session, id);
            fillModel(model, session);
            return "pos/fragments :: cartInner";
        });
    }

    @PostMapping("/cart/clear")
    public String clearCart(HttpSession session, RedirectAttributes ra) {
        return withCartLock(session, () -> {
            carts.discard(session);
            ra.addFlashAttribute("toastInfo", "Cart cleared.");
            return "redirect:/pos";
        });
    }

    @PostMapping("/cart/discount")
    public String setDiscount(@RequestParam DiscountType discountType,
                              @RequestParam(required = false) BigDecimal discountValue,
                              HttpSession session,
                              Model model,
                              HttpServletResponse response,
                              @AuthenticationPrincipal UserPrincipal principal) {
        return withCartLock(session, () -> {
            try {
                boolean admin = principal != null && principal.getRole() == Role.ADMIN;
                carts.setDiscount(session, discountType, discountValue, admin);
            } catch (BusinessRuleException e) {
                Toasts.send(response, e.getMessage(), "error");
            }
            fillModel(model, session);
            return "pos/fragments :: cartInner";
        });
    }

    @PostMapping("/cart/payment/{method}")
    public String setPayment(@PathVariable PaymentMethod method, HttpSession session, Model model) {
        return withCartLock(session, () -> {
            carts.setPaymentMethod(session, method);
            fillModel(model, session);
            return "pos/fragments :: cartInner";
        });
    }

    @PostMapping("/cart/tender")
    public String setTender(@RequestParam(required = false) BigDecimal amount,
                            HttpSession session,
                            Model model,
                            HttpServletResponse response) {
        return withCartLock(session, () -> {
            try {
                carts.setCashTendered(session, amount);
            } catch (BusinessRuleException e) {
                Toasts.send(response, e.getMessage(), "error");
            }
            fillModel(model, session);
            return "pos/fragments :: cartInner";
        });
    }

    /** Completes the sale in one transaction, then HTMX-redirects to the printable receipt. */
    @PostMapping("/checkout")
    public Object checkout(@RequestParam(required = false) UUID checkoutKey,
                           @RequestParam(required = false) BigDecimal expectedTotal,
                           HttpSession session,
                           Model model,
                           HttpServletResponse response,
                           @AuthenticationPrincipal UserPrincipal principal) {
        Supplier<Object> task = () -> {
            try {
                Cart cart = carts.getCart(session);
                User cashier = currentUser.getCurrent(principal);
                UUID key = checkoutKey != null ? checkoutKey : cart.getCheckoutKey();
                Optional<Sale> existing = sales.findCompleted(key, cashier);
                Sale sale;
                if (existing.isPresent()) {
                    sale = existing.get();
                } else {
                    if (cart.isEmpty()) {
                        throw new BusinessRuleException("The cart is empty.");
                    }
                    if (!key.equals(cart.getCheckoutKey())) {
                        throw new BusinessRuleException("This page was out of date. Please check the cart and try again.");
                    }
                    sale = completeOnce(cart, cashier, expectedTotal);
                }
                if (key.equals(cart.getCheckoutKey())) {
                    carts.clear(session);
                }
                return org.springframework.http.ResponseEntity.ok()
                        .header("HX-Redirect", "/sales/" + sale.getId() + "/receipt?print=1")
                        .build();
            } catch (InsufficientStockException e) {
                model.addAttribute("checkoutError", "Sale rejected — not enough stock for: " + String.join("; ", e.getIssues()));
                Toasts.send(response, "Sale rejected — not enough stock.", "error");
            } catch (OptimisticLockingFailureException e) {
                model.addAttribute("checkoutError", "Stock just changed. Please review the cart and try again.");
                Toasts.send(response, "Stock just changed. Please review the cart and try again.", "error");
            } catch (BusinessRuleException e) {
                model.addAttribute("checkoutError", e.getMessage());
                Toasts.send(response, e.getMessage(), "error");
            }
            fillModel(model, session);
            return "pos/fragments :: cartInner";
        };
        return withCartLock(session, task);
    }

    /**
     * Completes the sale, with one retry when stock changed at the same moment. If it fails because the same
     * checkout was already saved (another request, or a lost answer from the database), returns that sale.
     */
    private Sale completeOnce(Cart cart, User cashier, BigDecimal expectedTotal) {
        try {
            try {
                return sales.completeSale(cart, cashier, expectedTotal);
            } catch (OptimisticLockingFailureException ignored) {
                return sales.completeSale(cart, cashier, expectedTotal);
            }
        } catch (RuntimeException e) {
            return sales.findCompleted(cart.getCheckoutKey(), cashier).orElseThrow(() -> e);
        }
    }

    private void fillModel(Model model, HttpSession session) {
        model.addAttribute("cart", carts.view(session));
        model.addAttribute("checkoutKey", carts.getCart(session).getCheckoutKey());
        model.addAttribute("discountTypes", DiscountType.values());
        model.addAttribute("paymentMethods", PaymentMethod.values());
    }
}
