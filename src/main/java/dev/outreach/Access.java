package dev.outreach;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class Access extends OncePerRequestFilter {
    private final byte[] key;
    private long window;
    private int requests;

    private synchronized boolean available() {
        long minute = System.currentTimeMillis() / 60000;
        if (minute != window) {
            requests = 0;
            window = minute;
        }
        return ++requests <= 120;
    }

    Access(@Value("${API_KEY:}") String key) {
        this.key = key.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws IOException, ServletException {
        response.setHeader("Cache-Control","no-store");
        response.setHeader("X-Content-Type-Options","nosniff");
        String path = request.getRequestURI();
        if (request.getQueryString() != null || path.contains(";") || path.contains("%")) {
            response.setStatus(400);
            return;
        }
        if (path.equals("/") || path.equals("/status") || path.equals("/health") || path.equals("/ready")
                || path.startsWith("/actuator/health")) {
            chain.doFilter(request,response);
            return;
        }
        if (path.matches("/demo/(lookup|search|worklist|outcomes)")) {
            if (!available()) {
                response.setStatus(429);
                return;
            }
            byte[] body = request.getInputStream().readNBytes(4097);
            if (body.length > 4096) {
                response.setStatus(413);
                return;
            }
            request.setAttribute("tenant","demo");
            chain.doFilter(new HttpServletRequestWrapper(request) {
                @Override
                public ServletInputStream getInputStream() {
                    var input = new ByteArrayInputStream(body);
                    return new ServletInputStream() {
                        public int read() { return input.read(); }
                        public int read(byte[] bytes, int off, int len) { return input.read(bytes,off,len); }
                        public boolean isFinished() { return input.available() == 0; }
                        public boolean isReady() { return true; }
                        public void setReadListener(ReadListener listener) {
                            throw new UnsupportedOperationException();
                        }
                    };
                }
            },response);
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
