package com.example.shoppos.common.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/** Sends a user whose login has expired to the login page. */
public final class LoginPage {

    private LoginPage() {
    }

    /**
     * htmx follows a normal redirect by itself and puts the login page inside the current page.
     * The HX-Redirect header makes the browser open it as a page of its own.
     */
    public static void open(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String url = request.getContextPath() + "/login?expired";
        if (isHtmx(request)) {
            response.setHeader("HX-Redirect", url);
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        } else {
            response.sendRedirect(url);
        }
    }

    public static boolean isHtmx(HttpServletRequest request) {
        return "true".equalsIgnoreCase(request.getHeader("HX-Request"));
    }
}
