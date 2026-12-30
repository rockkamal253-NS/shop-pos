package com.example.shoppos.dashboard;

import com.example.shoppos.selfcheck.SelfCheckJob;
import com.example.shoppos.user.LoginCodeService;
import com.example.shoppos.user.UserPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
    private final LoginCodeService loginCodes;

    public DashboardController(DashboardService dashboard, BackupStatusService backups,
                               SelfCheckJob selfCheck, LoginCodeService loginCodes) {
        this.dashboard = dashboard;
        this.backups = backups;
        this.selfCheck = selfCheck;
        this.loginCodes = loginCodes;
    }

    @GetMapping("/dashboard")
    public String dashboard(@AuthenticationPrincipal UserPrincipal principal, Model model) {
        model.addAttribute("stats", dashboard.stats());
        model.addAttribute("backup", backups.status());
        model.addAttribute("check", selfCheck.lastResult());
        model.addAttribute("loginCode", principal == null ? null : loginCodes.status(principal.getId()));
        return "dashboard/dashboard";
    }
}
