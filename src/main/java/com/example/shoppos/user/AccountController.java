package com.example.shoppos.user;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/account")
public class AccountController {

    private final AccountService accountService;
    private final CurrentUserService currentUserService;
    private final UserSessionService userSessionService;
    private final TrustedBrowserLoginHandler trustedBrowserLoginHandler;

    public AccountController(AccountService accountService,
                             CurrentUserService currentUserService,
                             UserSessionService userSessionService,
                             TrustedBrowserLoginHandler trustedBrowserLoginHandler) {
        this.accountService = accountService;
        this.currentUserService = currentUserService;
        this.userSessionService = userSessionService;
        this.trustedBrowserLoginHandler = trustedBrowserLoginHandler;
    }

    @GetMapping("/password")
    public String showPasswordForm(Model model) {
        if (!model.containsAttribute("form")) {
            model.addAttribute("form", new PasswordChangeForm());
        }
        return "account/password";
    }

    @PostMapping("/password")
    public String changePassword(@AuthenticationPrincipal UserPrincipal principal,
                                 @Valid @ModelAttribute("form") PasswordChangeForm form,
                                 BindingResult binding,
                                 HttpServletRequest request,
                                 HttpServletResponse response,
                                 RedirectAttributes redirectAttributes) {
        User user = currentUserService.getCurrent(principal);
        boolean success = accountService.changePassword(user, form, binding);
        if (!success) {
            return "account/password";
        }
        userSessionService.expireOtherSessions(principal.getUsername(), request.getSession().getId());
        userSessionService.refreshCurrentSession(user, request, response);
        trustedBrowserLoginHandler.remember(response, user.getId(), user.getPassword());
        redirectAttributes.addFlashAttribute("toastSuccess", "Password changed.");
        return "redirect:/";
    }
}
