package com.example.shoppos.sale;

import com.example.shoppos.common.format.FormatService;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.common.web.NotFoundException;
import com.example.shoppos.user.CurrentUserService;
import com.example.shoppos.user.Role;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Controller
public class SaleReturnController {

    private final SaleService sales;
    private final SaleReturnService returns;
    private final CurrentUserService currentUser;
    private final FormatService fmt;

    public SaleReturnController(SaleService sales,
                                SaleReturnService returns,
                                CurrentUserService currentUser,
                                FormatService fmt) {
        this.sales = sales;
        this.returns = returns;
        this.currentUser = currentUser;
        this.fmt = fmt;
    }

    @GetMapping("/sales/{id}/return")
    public String showForm(@PathVariable Long id, Model model) {
        Sale sale = sales.get(id);
        SaleReturnForm form = new SaleReturnForm();
        form.setVersion(sale.getVersion());
        List<SaleReturnForm.Line> lines = new ArrayList<>();
        for (SaleItem item : sale.getItems()) {
            SaleReturnForm.Line line = new SaleReturnForm.Line();
            line.setSaleItemId(item.getId());
            line.setRestock(true);
            lines.add(line);
        }
        form.setLines(lines);

        populateModel(model, sale, form, null);
        return "sale/return";
    }

    @PostMapping("/sales/{id}/return")
    public String submit(@PathVariable Long id,
                         @ModelAttribute("form") SaleReturnForm form,
                         @AuthenticationPrincipal UserPrincipal principal,
                         Model model,
                         RedirectAttributes ra) {
        try {
            User admin = currentUser.getCurrent(principal);
            SaleReturn saved = returns.returnItems(id, form, admin);
            ra.addFlashAttribute("toastSuccess", successMessage(saved));
            return "redirect:/sales/" + id;
        } catch (SaleReturnService.StaleSaleException e) {
            ra.addFlashAttribute("toastError", e.getMessage());
            return "redirect:/sales/" + id;
        } catch (OptimisticLockingFailureException e) {
            ra.addFlashAttribute("toastError", SaleReturnService.STALE_SALE_MESSAGE);
            return "redirect:/sales/" + id;
        } catch (BusinessRuleException e) {
            Sale sale = sales.get(id);
            populateModel(model, sale, mergeSubmittedLines(sale, form), e.getMessage());
            return "sale/return";
        }
    }

    private void populateModel(Model model, Sale sale, SaleReturnForm form, String errorMessage) {
        model.addAttribute("sale", sale);
        model.addAttribute("form", form);
        model.addAttribute("blockedReason", returns.checkEligibility(sale));
        model.addAttribute("returnWindowDays", returns.getReturnWindowDays());
        model.addAttribute("errorMessage", errorMessage);
    }

    private SaleReturnForm mergeSubmittedLines(Sale sale, SaleReturnForm submitted) {
        Map<Long, SaleReturnForm.Line> byItemId = new HashMap<>();
        if (submitted != null && submitted.getLines() != null) {
            for (SaleReturnForm.Line line : submitted.getLines()) {
                if (line != null && line.getSaleItemId() != null) {
                    byItemId.putIfAbsent(line.getSaleItemId(), line);
                }
            }
        }
        SaleReturnForm merged = new SaleReturnForm();
        merged.setVersion(sale.getVersion());
        merged.setReason(submitted != null ? submitted.getReason() : "");
        List<SaleReturnForm.Line> lines = new ArrayList<>();
        for (SaleItem item : sale.getItems()) {
            SaleReturnForm.Line existing = byItemId.get(item.getId());
            if (existing != null) {
                lines.add(existing);
            } else {
                SaleReturnForm.Line blank = new SaleReturnForm.Line();
                blank.setSaleItemId(item.getId());
                blank.setRestock(true);
                lines.add(blank);
            }
        }
        merged.setLines(lines);
        return merged;
    }

    private String successMessage(SaleReturn saved) {
        BigDecimal refund = saved.getRefundAmount();
        if (refund.signum() == 0) {
            return "Return saved. Nothing to refund.";
        }
        String amount = fmt.money(refund);
        if (saved.getSale().getPaymentMethod() == PaymentMethod.CARD) {
            return "Return saved. Refund " + amount + " to the customer's card on the card machine.";
        }
        return "Return saved. Give the customer " + amount + " in cash.";
    }

    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String handleNotFound(HttpServletRequest request,
                                 @AuthenticationPrincipal UserPrincipal principal,
                                 Model model) {
        if (request != null) {
            model.addAttribute("currentPath", request.getRequestURI());
        }
        if (principal != null) {
            model.addAttribute("currentUserId", principal.getId());
            model.addAttribute("currentUserName", principal.getDisplayName());
            model.addAttribute("currentUserRole", principal.getRole().name());
            model.addAttribute("isAdmin", principal.getRole() == Role.ADMIN);
        } else {
            model.addAttribute("isAdmin", false);
        }
        return "error/404";
    }
}
