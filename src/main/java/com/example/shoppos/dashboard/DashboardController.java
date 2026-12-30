package com.example.shoppos.dashboard;

import com.example.shoppos.selfcheck.SelfCheckJob;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
@RequestMapping("/admin")
public class DashboardController {

    private final DashboardService dashboard;
    private final BackupStatusService backups;
    private final SelfCheckJob selfCheck;

    public DashboardController(DashboardService dashboard, BackupStatusService backups,
                               SelfCheckJob selfCheck) {
        this.dashboard = dashboard;
        this.backups = backups;
        this.selfCheck = selfCheck;
    }

    @GetMapping("/dashboard")
    public String dashboard(Model model) {
        model.addAttribute("stats", dashboard.stats());
        model.addAttribute("backup", backups.status());
        model.addAttribute("check", selfCheck.lastResult());
        return "dashboard/dashboard";
    }
}
