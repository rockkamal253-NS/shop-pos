package com.example.shoppos.dashboard;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
@RequestMapping("/admin")
public class DashboardController {

    private final DashboardService dashboard;
    private final BackupStatusService backups;

    public DashboardController(DashboardService dashboard, BackupStatusService backups) {
        this.dashboard = dashboard;
        this.backups = backups;
    }

    @GetMapping("/dashboard")
    public String dashboard(Model model) {
        model.addAttribute("stats", dashboard.stats());
        model.addAttribute("backup", backups.status());
        return "dashboard/dashboard";
    }
}
