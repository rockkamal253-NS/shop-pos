package com.example.shoppos.web;

import com.example.shoppos.common.web.BusinessRuleException;
import com.example.shoppos.common.web.LoginPage;
import com.example.shoppos.common.web.NotFoundException;
import com.example.shoppos.common.web.Toasts;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.ui.Model;
import org.springframework.validation.BindException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.net.URI;
import java.sql.SQLException;

/**
 * Global fallback handling: turns constraint conflicts, rule violations and
 * concurrent-edit conflicts into friendly redirect toasts, and everything
 * unexpected into the styled 500 page. A wrong request gets the styled 4xx page,
 * and {@link NotFoundException} and missing static files the styled 404 page.
 */
@ControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** The standard SQL code for "this value must be unique", the same in H2 and PostgreSQL. */
    private static final String UNIQUE_VIOLATION = "23505";

    /**
     * @ModelAttribute methods do not run for exception handlers, so the error pages
     * (which use the normal layout) get the user, role and menu flags from here.
     * Null when the handler is built by hand in a standalone test.
     */
    @Autowired(required = false)
    private CurrentUserAdvice currentUserAdvice;

    @ExceptionHandler(DataIntegrityViolationException.class)
    public Object handleDataIntegrity(DataIntegrityViolationException e, HttpServletRequest request, HttpServletResponse response, RedirectAttributes ra) {
        String message = isDuplicate(e)
                ? "Another record already uses this value. Please choose a different one."
                : "This record is referenced by other data and cannot be changed or removed.";
        return friendlyError(message, request, response, ra);
    }

    /** Two people can save the same value at the same moment; then only the database notices it. */
    private static boolean isDuplicate(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && UNIQUE_VIOLATION.equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    @ExceptionHandler(BusinessRuleException.class)
    public Object handleBusinessRule(BusinessRuleException e, HttpServletRequest request, HttpServletResponse response, RedirectAttributes ra) {
        return friendlyError(e.getMessage(), request, response, ra);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public Object handleOptimisticLock(HttpServletRequest request, HttpServletResponse response, RedirectAttributes ra) {
        return friendlyError("Someone else updated this record just now. Please try again.", request, response, ra);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public Object handleTypeMismatch(MethodArgumentTypeMismatchException e, HttpServletRequest request, HttpServletResponse response, RedirectAttributes ra) {
        String name = e.getName() != null && !e.getName().isBlank() ? e.getName() : "parameter";
        return friendlyError("Invalid value for \"" + name + "\".", request, response, ra);
    }

    private Object friendlyError(String message, HttpServletRequest request, HttpServletResponse response, RedirectAttributes ra) {
        if (LoginPage.isHtmx(request)) {
            response.setHeader("HX-Reswap", "none");
            Toasts.send(response, message, "error");
            return ResponseEntity.ok().build();
        }
        ra.addFlashAttribute("toastError", message);
        return redirectBack(request);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String handleNoResource(NoResourceFoundException e, HttpServletRequest request, Model model) {
        log.debug("Static resource not found: {}", request.getRequestURI());
        addPageChrome(model, request);
        return "error/404";
    }

    /** An unknown id (product, category, sale ...): the styled 404 page instead of the catch-all 500. */
    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String handleNotFound(HttpServletRequest request, Model model) {
        addPageChrome(model, request);
        return "error/404";
    }

    /**
     * Security exceptions thrown inside a controller or service (for example by
     * {@code @PreAuthorize}) are rethrown so Spring Security turns them into a 403
     * or a login redirect, instead of the catch-all below turning them into a 500.
     */
    @ExceptionHandler({AccessDeniedException.class, AuthenticationException.class})
    public void rethrowSecurityException(RuntimeException e) {
        throw e;
    }

    /**
     * The request itself is wrong: a value is missing or unreadable, or the address does not accept this
     * method. That is a 4xx answer, not a server error, so it does not fill the log with stack traces.
     */
    @ExceptionHandler({ServletRequestBindingException.class, BindException.class,
            HttpRequestMethodNotSupportedException.class, HttpMediaTypeException.class})
    public String handleWrongRequest(Exception e, HttpServletRequest request, HttpServletResponse response, Model model) {
        log.debug("Wrong request to {}", request.getRequestURI(), e);
        HttpStatusCode status = HttpStatus.BAD_REQUEST;
        if (e instanceof ErrorResponse error) {
            status = error.getStatusCode();
            error.getHeaders().forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
        }
        response.setStatus(status.value());
        model.addAttribute("status", status.value());
        addPageChrome(model, request);
        return "error/4xx";
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public String handleUnexpected(Exception e, HttpServletRequest request, Model model) {
        log.error("Unhandled exception", e);
        addPageChrome(model, request);
        return "error/500";
    }

    private void addPageChrome(Model model, HttpServletRequest request) {
        if (currentUserAdvice != null) {
            currentUserAdvice.addCommonAttributes(model,
                    SecurityContextHolder.getContext().getAuthentication(), request);
        } else {
            model.addAttribute("currentPath", request.getRequestURI());
        }
    }

    private String redirectBack(HttpServletRequest request) {
        String referer = request.getHeader("Referer");
        if (referer != null) {
            try {
                URI uri = URI.create(referer);
                String path = uri.getRawPath();
                // Only go back to a page on this site: a Referer from another host, or a path
                // starting with "//" or "/\\" (which browsers read as another host), goes home.
                boolean sameHost = uri.getHost() == null || uri.getHost().equalsIgnoreCase(request.getServerName());
                if (sameHost && path != null && path.startsWith("/")
                        && !path.startsWith("//") && !path.startsWith("/\\")) {
                    return "redirect:" + path + (uri.getRawQuery() != null ? "?" + uri.getRawQuery() : "");
                }
            } catch (IllegalArgumentException ignored) {
                // fall through
            }
        }
        return "redirect:/";
    }
}
