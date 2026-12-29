package com.example.shoppos.inventory;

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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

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
    public String adjustForm(@RequestParam(required = false) Long productId, Model model) {
        model.addAttribute("form", new StockAdjustForm());
        addProduct(productId, model);
        if (productId != null) {
            StockAdjustForm form = new StockAdjustForm();
            form.setProductId(productId);
            model.addAttribute("form", form);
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
            addProduct(form.getProductId(), model);
            return "inventory/adjust";
        }
        try {
            Product product = inventory.adjust(form, currentUser.getCurrent(principal));
            ra.addFlashAttribute("toastSuccess", "Stock adjusted for \"" + product.getName()
                    + "\". New quantity: " + product.getStockQuantity() + ".");
            return "redirect:/inventory/movements?productId=" + product.getId();
        } catch (BusinessRuleException e) {
            model.addAttribute("adjustError", e.getMessage());
            addProduct(form.getProductId(), model);
            return "inventory/adjust";
        }
    }

    /** The chosen product, or the list to choose from. The list can be long, so it is loaded only when shown. */
    private void addProduct(Long productId, Model model) {
        Product selected = productId != null ? products.find(productId).orElse(null) : null;
        model.addAttribute("selected", selected);
        if (selected == null) {
            model.addAttribute("products", products.listAll());
        }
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
