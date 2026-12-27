package com.example.shoppos.audit;

import org.springframework.data.domain.Page;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
@RequestMapping("/admin/audit")
public class AuditController {

    private final AuditLogService auditLogService;

    public AuditController(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    @GetMapping
    public String list(@ModelAttribute("filter") AuditFilterForm filter,
                       BindingResult binding,
                       @RequestParam(defaultValue = "0") int page,
                       Model model) {
        model.addAttribute("actions", AuditAction.values());

        if (binding.hasErrors()) {
            model.addAttribute("errorMessage", "One of the filters is not valid.");
            model.addAttribute("page", Page.empty());
            return "audit/list";
        }
        if (filter.getFrom() != null && filter.getTo() != null && filter.getFrom().isAfter(filter.getTo())) {
            model.addAttribute("errorMessage", "The start date must be on or before the end date.");
            model.addAttribute("page", Page.empty());
            return "audit/list";
        }

        Page<AuditEntry> result = auditLogService.search(filter, page);
        model.addAttribute("page", result);
        return "audit/list";
    }
}
