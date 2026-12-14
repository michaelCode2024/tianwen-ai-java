package com.ruoyi.web.controller.tianwen;

import com.ruoyi.tianwen.service.impl.TianwenPassCodeService;
import com.ruoyi.tianwen.service.impl.TianwenPassContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 解析并校验请求头 {@code X-Tianwen-Pass} 的全局过滤器。
 *
 * <p>仅对 {@code /api/h5/} 路径生效；有效口令写入 {@link TianwenPassContext}，
 * 并在请求结束时清理线程上下文。
 */
@Component
public class TianwenPassFilter extends OncePerRequestFilter {

    private final TianwenPassCodeService passCodeService;

    public TianwenPassFilter(TianwenPassCodeService passCodeService) {
        this.passCodeService = passCodeService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException, IOException {
        String uri = request.getRequestURI();
        if (uri == null || !uri.startsWith("/api/h5/")) {
            filterChain.doFilter(request, response);
            return;
        }
        try {
            String rawCode = request.getHeader("X-Tianwen-Pass");
            if (rawCode == null || rawCode.isBlank()) {
                rawCode = request.getParameter("passCode");
            }
            if (rawCode != null && !rawCode.isBlank()) {
                Map<String, Object> verified = passCodeService.verifyPassCode(rawCode);
                if (Boolean.TRUE.equals(verified.get("valid"))) {
                    TianwenPassContext.set(verified);
                }
            }
            filterChain.doFilter(request, response);
        } finally {
            TianwenPassContext.clear();
        }
    }
}
