package com.example.shoppos.common.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.resource.ResourceUrlEncodingFilter;
import org.springframework.web.servlet.resource.ResourceUrlProvider;

import java.io.IOException;

/**
 * Puts the content hash into links to static files: /css/app.css becomes /css/app-&lt;hash&gt;.css.
 * Replaces Spring's own filter, which looks for a static file behind EVERY link of a page. The POS
 * has several links per product, so that made it clearly slower.
 */
@Component
@ConditionalOnWebApplication
public class StaticLinkFilter extends ResourceUrlEncodingFilter {

    private final ResourceUrlProvider staticFiles;

    public StaticLinkFilter(ResourceUrlProvider staticFiles) {
        this.staticFiles = staticFiles;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        chain.doFilter(request, new HttpServletResponseWrapper((HttpServletResponse) response) {
            @Override
            public String encodeURL(String url) {
                String hashed = isStatic(url) ? staticFiles.getForLookupPath(url) : null;
                return super.encodeURL(hashed != null ? hashed : url);
            }
        });
    }

    private static boolean isStatic(String url) {
        return url.startsWith("/css/") || url.startsWith("/js/") || url.startsWith("/vendor/")
                || url.startsWith("/fonts/") || url.equals("/favicon.svg");
    }
}
