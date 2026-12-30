package com.example.shoppos.user;

import com.example.shoppos.common.web.BusinessRuleException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.Clock;
import java.util.List;

/** The page that asks for the code at the sign-in, and the page where an admin turns the login code on or off. */
@Controller
public class LoginCodeController {

    static final String WRONG_CODE = "That code is not right, or it was already used. Wait for the next code and try again.";
    static final String WAIT = "Too many wrong codes. Try again later, or ask another admin to turn off your login code.";
    /** Encrypted, because sessions can be saved to a file. */
    private static final String NEW_SECRET = LoginCodeController.class.getName() + ".NEW_SECRET";
    private static final String PAGE = "redirect:/account/code";

    private final LoginCodeService loginCodes;
    private final LoginCodeCheck check;
    private final AccountService accounts;
    private final CurrentUserService currentUser;
    private final UserSessionService sessions;
    private final Clock clock;

    public LoginCodeController(LoginCodeService loginCodes, LoginCodeCheck check, AccountService accounts,
                               CurrentUserService currentUser, UserSessionService sessions, Clock clock) {
        this.loginCodes = loginCodes;
        this.check = check;
        this.accounts = accounts;
        this.currentUser = currentUser;
        this.sessions = sessions;
        this.clock = clock;
    }

    @GetMapping("/login/code")
    public String askForCode(@RequestParam(required = false) String error, @RequestParam(required = false) String wait,
                             HttpServletRequest request, Model model) {
        if (PendingLogin.find(request, clock.instant()) == null) {
            return "redirect:/login";
        }
        if (error != null) {
            model.addAttribute("errorMessage", WRONG_CODE);
        }
        if (wait != null) {
            model.addAttribute("errorMessage", WAIT);
        }
        return "login-code";
    }

    @GetMapping("/account/code")
    public String show(@AuthenticationPrincipal UserPrincipal principal, HttpSession session, Model model) {
        LoginCodeService.Status status = loginCodes.status(principal.getId());
        model.addAttribute("status", status);
        if (!status.on() && session.getAttribute(NEW_SECRET) instanceof String encrypted) {
            // In groups of 4, which are easier to type.
            model.addAttribute("secret", loginCodes.readSecret(principal.getId(), encrypted).replaceAll("(.{4})(?=.)", "$1 "));
        }
        return "account/code";
    }

    /** The password again: a browser left open must not be enough to lock its owner out. */
    @PostMapping("/account/code/start")
    public String start(@AuthenticationPrincipal UserPrincipal principal, @RequestParam(required = false) String password,
                        HttpSession session, RedirectAttributes redirect) {
        accounts.passwordProblem(currentUser.getCurrent(principal), password).ifPresentOrElse(
                problem -> redirect.addFlashAttribute("problem", problem),
                () -> session.setAttribute(NEW_SECRET, loginCodes.newSecret(principal.getId())));
        return PAGE;
    }

    @PostMapping("/account/code/cancel")
    public String cancel(HttpSession session) {
        session.removeAttribute(NEW_SECRET);
        return PAGE;
    }

    @PostMapping("/account/code/on")
    public String turnOn(@AuthenticationPrincipal UserPrincipal principal, @RequestParam(required = false) String code,
                         HttpSession session, RedirectAttributes redirect) {
        if (!(session.getAttribute(NEW_SECRET) instanceof String encrypted)) {
            throw new BusinessRuleException("Start again: the new key is no longer known.");
        }
        List<String> backupCodes = loginCodes.turnOn(principal.getId(), encrypted, code);
        if (backupCodes.isEmpty()) {
            redirect.addFlashAttribute("problem", "That code is not right. Check the key and the time on your phone, then type the newest code.");
            return PAGE;
        }
        session.removeAttribute(NEW_SECRET);
        // Other browsers signed in with the password only.
        sessions.expireOtherSessions(principal.getUsername(), session.getId());
        redirect.addFlashAttribute("backupCodes", backupCodes);
        return PAGE;
    }

    @PostMapping("/account/code/backup")
    public String renewBackupCodes(@AuthenticationPrincipal UserPrincipal principal,
                                   @RequestParam(required = false) String code, RedirectAttributes redirect) {
        if (isRight(principal, code, redirect)) {
            redirect.addFlashAttribute("backupCodes", loginCodes.renewBackupCodes(principal.getId()));
        }
        return PAGE;
    }

    @PostMapping("/account/code/off")
    public String turnOff(@AuthenticationPrincipal UserPrincipal principal,
                          @RequestParam(required = false) String code, RedirectAttributes redirect) {
        if (isRight(principal, code, redirect)) {
            loginCodes.turnOff(principal.getId());
            redirect.addFlashAttribute("toastSuccess", "Login code turned off.");
        }
        return PAGE;
    }

    private boolean isRight(UserPrincipal principal, String code, RedirectAttributes redirect) {
        LoginCodeCheck.Result result = check.check(principal, code);
        if (result != LoginCodeCheck.Result.RIGHT) {
            redirect.addFlashAttribute("problem", result == LoginCodeCheck.Result.WAIT ? WAIT : WRONG_CODE);
        }
        return result == LoginCodeCheck.Result.RIGHT;
    }
}
