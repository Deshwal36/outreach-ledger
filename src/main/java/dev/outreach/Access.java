package dev.outreach;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class Access extends OncePerRequestFilter {
    private final byte[] key;

    Access(@Value("${API_KEY:}") String key) {
        this.key = key.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws IOException, ServletException {
        response.setHeader("Cache-Control","no-store");
        response.setHeader("X-Content-Type-Options","nosniff");
        String path = request.getRequestURI();
        if (request.getQueryString() != null) {
            response.setStatus(400);
            return;
        }
        if (path.equals("/") || path.equals("/health") || path.equals("/ready")
                || path.startsWith("/actuator/health")) {
            chain.doFilter(request,response);
            return;
        }
        String supplied = request.getHeader("X-API-Key");
        if (key.length == 0 || supplied == null ||
                !MessageDigest.isEqual(key, supplied.getBytes(StandardCharsets.UTF_8))) {
            response.setStatus(401);
            return;
        }
        request.setAttribute("tenant","exports");
        chain.doFilter(request,response);
    }
}
