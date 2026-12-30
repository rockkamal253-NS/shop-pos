package com.example.shoppos.report;

import com.example.shoppos.day.BusinessDays;
import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.user.CurrentUserService;
import com.example.shoppos.user.User;
import com.example.shoppos.user.UserPrincipal;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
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

import java.time.LocalDate;

@Controller
@RequestMapping("/admin/reports/closing")
public class DayClosingController {

    private final DayClosingService dayClosingService;
    private final CurrentUserService currentUserService;
    private final BusinessDays days;

    public DayClosingController(DayClosingService dayClosingService, CurrentUserService currentUserService,
                                BusinessDays days) {
        this.days = days;
        this.dayClosingService = dayClosingService;
        this.currentUserService = currentUserService;
    }

    @GetMapping
    public String show(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                       Model model) {
        fillModel(model, date);
        if (!model.containsAttribute("form")) {
            model.addAttribute("form", new DayClosingForm());
        }
        return "report/closing";
    }

    @PostMapping
    public String close(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                        @Valid @ModelAttribute("form") DayClosingForm form,
                        BindingResult bindingResult,
                        @AuthenticationPrincipal UserPrincipal principal,
                        RedirectAttributes ra,
                        Model model) {
        if (bindingResult.hasErrors()) {
            fillModel(model, date);
            return "report/closing";
        }
        try {
            User admin = currentUserService.getCurrent(principal);
            dayClosingService.close(date, form.getOpeningFloat(), form.getCountedCash(), admin);
            ra.addFlashAttribute("toastSuccess", "Day closed.");
        } catch (BusinessRuleException e) {
            ra.addFlashAttribute("toastError", e.getMessage());
        }
        return "redirect:/admin/reports/closing?date=" + date;
    }

    private void fillModel(Model model, LocalDate date) {
        DayClosingService.DaySummary summary = dayClosingService.day(date);
        model.addAttribute("summary", summary);
        model.addAttribute("isToday", summary.date().equals(days.today()));
    }
}
