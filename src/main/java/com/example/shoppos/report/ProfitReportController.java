package com.example.shoppos.report;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.LocalDate;

@Controller
@RequestMapping("/admin/reports")
public class ProfitReportController {

    private final ProfitReportService profitReportService;

    public ProfitReportController(ProfitReportService profitReportService) {
        this.profitReportService = profitReportService;
    }

    @GetMapping("/profit")
    public String profit(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                         Model model) {
        model.addAttribute("report", profitReportService.report(from, to));
        return "report/profit";
    }
}
