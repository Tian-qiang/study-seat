package cn.studyseat;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 桌面版只允许本机地址。禁止其他网站向本机服务发起写请求。 */
@Component
class SameOriginFilter extends OncePerRequestFilter {
    private static final Set<String> LOCAL = Set.of("127.0.0.1", "localhost", "::1", "[::1]");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "SAMEORIGIN");
        response.setHeader("Referrer-Policy", "same-origin");
        if (request.getRequestURI().startsWith("/api/")) {
            response.setHeader("Cache-Control", "no-store");
        }
        if (!LOCAL.contains(request.getServerName()) ||
                (!"GET".equals(request.getMethod()) && !"HEAD".equals(request.getMethod()) && !sameOrigin(request))) {
            response.setStatus(403);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType("application/json");
            response.getWriter().write("{\"message\":\"请在本机预约页面内操作\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean sameOrigin(HttpServletRequest request) {
        String site = request.getHeader("Sec-Fetch-Site");
        if (site != null && !site.equals("same-origin") && !site.equals("none")) return false;
        String origin = request.getHeader("Origin");
        if (origin == null) return true; // 命令行客户端没有浏览器的 Origin 头。
        try {
            URI uri = URI.create(origin);
            int port = uri.getPort() == -1 ? (request.isSecure() ? 443 : 80) : uri.getPort();
            return request.getServerName().equalsIgnoreCase(uri.getHost())
                    && request.getScheme().equalsIgnoreCase(uri.getScheme())
                    && request.getServerPort() == port;
        } catch (IllegalArgumentException invalidUri) {
            return false;
        }
    }
}
