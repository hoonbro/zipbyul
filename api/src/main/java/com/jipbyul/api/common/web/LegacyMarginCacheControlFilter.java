package com.jipbyul.api.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Phase 0 공개 surface가 브라우저·CDN 캐시에서 legacy 값을 재사용하지 못하게 한다. */
@Component
public final class LegacyMarginCacheControlFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException, IOException {
        if ("GET".equals(request.getMethod()) && isLegacyMarginSurface(request.getRequestURI())) {
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("Deprecation", "true");
        }
        filterChain.doFilter(request, response);
    }

    static boolean isLegacyMarginSurface(String path) {
        return "/v1/announcements".equals(path)
                || path.startsWith("/v1/announcements/")
                || "/v1/feed/home".equals(path)
                || "/v1/calendar".equals(path);
    }
}
