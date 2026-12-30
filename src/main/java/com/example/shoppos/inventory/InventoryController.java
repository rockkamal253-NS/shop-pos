package com.example.shoppos.inventory;

import com.example.shoppos.common.format.FormatService;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.product.Product;
import com.example.shoppos.product.ProductService;
import com.example.shoppos.user.CurrentUserService;
import com.example.shoppos.user.UserPrincipal;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Optional;

@Controller
@RequestMapping("/inventory")
public class InventoryController {

    private final InventoryService inventory;
    private final ProductService products;
    private final CurrentUserService currentUser;

    public InventoryController(InventoryService inventory, ProductService products, CurrentUserService currentUser) {
        this.inventory = inventory;
        this.products = products;
        this.currentUser = currentUser;
    }

    @GetMapping("/adjust")
    public String adjustForm(@RequestParam(required = false) Long productId,
                             @RequestParam(required = false) String q,
                             @RequestHeader(name = "HX-Request", required = false) boolean whileTyping,
                             Model model) {
        StockAdjustForm form = new StockAdjustForm();
        form.setProductId(productId);
        model.addAttribute("form", form);
        Page<Product> results = addProduct(productId, q, model);
        // Enter, or a scanned barcode, opens the product at once when it is clear which one is meant.
        if (results != null && !whileTyping && q != null && !q.isBlank()) {
            Optional<Product> meant = clearMatch(results, q.trim());
            if (meant.isPresent()) {
                return "redirect:/inventory/adjust?productId=" + meant.get().getId();
            }
        }
        return "inventory/adjust";
    }

    @PostMapping("/adjust")
    public String adjust(@Valid @ModelAttribute("form") StockAdjustForm form,
                         BindingResult binding,
                         @AuthenticationPrincipal UserPrincipal principal,
                         Model model,
                         RedirectAttributes ra) {
        if (binding.hasErrors()) {
            addProduct(form.getProductId(), null, model);
            return "inventory/adjust";
        }
        try {
            Product product = inventory.adjust(form, currentUser.getCurrent(principal));
            ra.addFlashAttribute("toastSuccess", "Stock adjusted for \"" + FormatService.isolate(product.getName())
                    + "\". New quantity: " + product.getStockQuantity() + ".");
            return "redirect:/inventory/movements?productId=" + product.getId();
        } catch (BusinessRuleException e) {
            model.addAttribute("adjustError", e.getMessage());
            addProduct(form.getProductId(), null, model);
            return "inventory/adjust";
        }
    }

    /** Adds the chosen product. Without one, adds and returns the first products that match the search. */
    private Page<Product> addProduct(Long productId, String q, Model model) {
        Product selected = productId != null ? products.find(productId).orElse(null) : null;
        model.addAttribute("selected", selected);
        if (selected != null) {
            return null;
        }
        Page<Product> results = products.search(q, 0);
        model.addAttribute("q", q);
        model.addAttribute("results", results);
        return results;
    }

    private static Optional<Product> clearMatch(Page<Product> results, String q) {
        if (results.getTotalElements() == 1) {
            return results.stream().findFirst();
        }
        return results.stream()
                .filter(p -> p.getBarcode().equalsIgnoreCase(q) || p.getSku().equalsIgnoreCase(q))
                .findFirst();
    }

    @GetMapping("/movements")
    public String movements(@RequestParam Long productId,
                            @RequestParam(defaultValue = "0") int page,
                            Model model) {
        Product product = products.get(productId);
        Page<StockMovement> result = inventory.movements(productId, page);
        model.addAttribute("product", product);
        model.addAttribute("page", result);
        return "inventory/movements";
    }

}
