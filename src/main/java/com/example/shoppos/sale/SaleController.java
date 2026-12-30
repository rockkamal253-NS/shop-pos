package com.example.shoppos.sale;

import com.example.shoppos.day.BusinessDays;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.common.web.NotFoundException;
import com.example.shoppos.user.CurrentUserService;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserAdminService;
import com.example.shoppos.user.UserPrincipal;
import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDateTime;

@Controller
public class SaleController {

    private final SaleService sales;
    private final UserAdminService users;
    private final CurrentUserService currentUser;
    private final BusinessDays days;

    public SaleController(SaleService sales, UserAdminService users, CurrentUserService currentUser,
                          BusinessDays days) {
        this.days = days;
        this.sales = sales;
        this.users = users;
        this.currentUser = currentUser;
    }

    /** Printable 80mm thermal receipt. Available to both roles (cashiers print their own sales). */
    @GetMapping("/sales/{id}/receipt")
    public String receipt(@PathVariable Long id,
                          @AuthenticationPrincipal UserPrincipal principal,
                          Model model) {
        Sale sale = sales.get(id);
        if (principal == null || principal.getRole() != Role.ADMIN) {
            Long currentUserId = principal != null ? principal.getId() : null;
            if (currentUserId == null || !sale.getCashier().getId().equals(currentUserId)) {
                throw new NotFoundException("Sale not found: " + id);
            }
        }
        model.addAttribute("sale", sale);
        return "sale/receipt";
    }

    @GetMapping("/sales")
    public String list(@ModelAttribute("filter") SaleFilterForm filter,
                       @RequestParam(defaultValue = "0") int page,
                       Model model) {
        LocalDateTime from = filter.getFrom() != null ? filter.getFrom().atStartOfDay() : null;
        LocalDateTime to = filter.getTo() != null ? filter.getTo().plusDays(1).atStartOfDay() : null;
        Page<Sale> result = sales.search(from, to, filter.getCashierId(), page);
        model.addAttribute("page", result);
        model.addAttribute("sellers", users.listUsers());
        return "sale/list";
    }

    @GetMapping("/sales/{id}")
    public String detail(@PathVariable Long id, Model model) {
        Sale sale = sales.get(id);
        model.addAttribute("sale", sale);
        model.addAttribute("dayClosed", sales.isDayClosed(sale));
        model.addAttribute("todayClosed", days.isTodayClosed());
        return "sale/detail";
    }

    /** ADMIN only (enforced by security + service): undo a sale and restore stock. */
    @PostMapping("/sales/{id}/void")
    public String voidSale(@PathVariable Long id,
                           @RequestParam(name = "reason", required = false) String reason,
                           @AuthenticationPrincipal UserPrincipal principal,
                           RedirectAttributes ra) {
        try {
            User admin = currentUser.getCurrent(principal);
            sales.voidSale(id, admin, reason);
            ra.addFlashAttribute("toastSuccess", "Sale #" + id + " voided. Stock has been restored.");
        } catch (BusinessRuleException e) {
            ra.addFlashAttribute("toastError", e.getMessage());
        }
        return "redirect:/sales/" + id;
    }
}
