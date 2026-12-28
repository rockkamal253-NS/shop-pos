# TASK-32 — Faster pages: browsers keep the CSS, JavaScript and font

Branch: `faster-pages` (from `origin/main`, AFTER TASK-24 is merged). Do ONLY this task. Read RULES.md, DB-RULES.md, WORKING-PRINCIPLES.md and AWAY-MODE.md first.

## Problem
Spring Security tells the browser never to keep anything (`Cache-Control: no-cache, no-store`). That is right for pages, because they show private data. But it also covers public files: `app.css` (26 KB), `htmx.min.js` (51 KB), the font (48 KB) and `app.js` (5 KB). So the browser downloads about 130 KB again on every page, uncompressed. On a slow shop Wi-Fi that is what makes the app feel slow.

## What to change (already tried and measured; follow it)
1. `src/main/resources/application.yml`, under `spring:`
```yaml
  web:
    resources:
      # Browsers keep CSS, JS and fonts for a year. The file name contains a hash of the content,
      # so a changed file gets a new address and an update is seen at once.
      cache:
        cachecontrol:
          max-age: 365d
      chain:
        strategy:
          content:
            enabled: true
            paths: /css/**,/js/**,/vendor/**,/fonts/**,/favicon*.svg
```
and at the top level:
```yaml
server:
  compression:
    enabled: true
    # Only public files. Pages are not compressed, because they contain secrets such as the CSRF token.
    mime-types: text/css,text/javascript,application/javascript
```
2. `src/main/resources/application-dev.yml`, under `spring:`: `web.resources.chain.cache: false`, so a changed CSS file is seen in development without a restart.

3. NEW `src/main/java/com/example/shoppos/common/config/StaticLinkFilter.java`:
```java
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
```
4. `SecurityConfig` and `ActiveUserFilter`: `/favicon*.svg` is public, like the CSS. Without this, Spring remembers the blocked icon and opens it after the login instead of the home page. The `*` in the `paths` setting is needed too: without it the icon with a hash is a 404.

The filter writes `/css/app-<hash>.css` into the pages, because the templates use `@{/css/app.css}`. Spring corrects the font address inside `app.css`. No template changes.

Why an own filter: with Spring's own one the POS page took 21.7 ms on the server instead of 15.8 ms (1,000 products, PostgreSQL). With this one it takes 15.7 ms. Spring Boot leaves its own filter out when a bean of this type exists, so keep `extends ResourceUrlEncodingFilter`. Keep `@ConditionalOnWebApplication`: without it 83 existing tests fail, because they start the app without its web part. Do not call a bean from the templates instead: Thymeleaf forbids that inside `th:href` and `th:src`.

Measured result: the first visit downloads 73 KB instead of 131 KB, and later pages download none of these files again.

## Files in scope (nothing else)
- CHANGED: `src/main/resources/application.yml`, `src/main/resources/application-dev.yml` (ONLY the lines above)
- NEW: `src/main/java/com/example/shoppos/common/config/StaticLinkFilter.java`, `src/test/java/com/example/shoppos/common/web/StaticFilesTest.java`
- CHANGED: `common/config/SecurityConfig.java`, `user/ActiveUserFilter.java` (ONLY the icon)
- CHANGED docs: `docs/security.md`, `docs/architecture.md`, `docs/README.md` (ONLY the edits under "Docs")
- `TASK-32-faster-pages.md` (this file)
- NO change to templates, CSS, JavaScript, any other Java main code, `application-prod.yml`, `pom.xml` or an existing test.

## Task rules (Turbo mode: every command runs the moment you write it)
- Allowed: the git commands in the prompt, `./mvnw` commands, read-only commands. Forbidden: rm (except `target/`), git reset/clean/rebase/stash, branch deletion, any push other than the one in the prompt. Never touch `data/` or any `*.mv.db` file.
- If a command fails twice, or `git status` shows a file outside scope: STOP and report.

## Tests: `StaticFilesTest`
`@SpringBootTest(webEnvironment = RANDOM_PORT)`, profile `test`, `java.net.http.HttpClient` (MockMvc does not compress). Write it first and record which cases fail on the unchanged code.

| Case | Expected |
|---|---|
| The login page | links to `/css/app-<32 hex characters>.css`; its own `Cache-Control` still contains `no-store` |
| That CSS address | 200, `Cache-Control` contains `max-age=31536000` and not `no-store` |
| The font address found inside that CSS | contains a hash; opens with 200 and `max-age=31536000`, without a login |
| `/js/app.js` and `/vendor/htmx.min.js` as linked on `/pos` for a signed-in cashier | with a hash, 200, `max-age=31536000` |
| The tab icon as linked on the login page | with a hash, 200, `max-age=31536000`, without a login; signing in afterwards opens the home page |
| The CSS with `Accept-Encoding: gzip` | `Content-Encoding: gzip`, and fewer than 10,000 bytes |
| The login page with `Accept-Encoding: gzip` | NOT compressed |
| `/css/app-00000000000000000000000000000000.css` (wrong hash) | not 200, and no `max-age=31536000` |
| Spring's filter is replaced | the only bean of type `ResourceUrlEncodingFilter` is a `StaticLinkFilter` |
| `/products` for a signed-in cashier | still `no-store`: private pages must never be kept |

## Docs
- `docs/security.md`, "Browser protections": pages are never kept (`no-store`); public files are kept for a year and have a hash in their name; only public files are compressed, and why.
- `docs/architecture.md`: one sentence about the hash in the file names.
- `docs/README.md`: add TASK-32 to the sentence that lists the tasks.

## Done when
`./mvnw -q clean verify` passes with 0 skipped tests (Docker running), every case in the table has a test, and the browser check in the prompt is done.

## Out of scope (list as follow-ups, do not do)
Compressing pages, a CDN, smaller CSS, faster database queries.
