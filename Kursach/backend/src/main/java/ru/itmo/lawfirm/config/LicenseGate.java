package ru.itmo.lawfirm.config;

import java.io.IOException;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.itmo.lawfirm.service.LicenseService;

// Installed only in the Spring Security filter chain.
public class LicenseGate extends OncePerRequestFilter {
    private final LicenseService licenses;

    public LicenseGate(LicenseService licenses) {
        this.licenses = licenses;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        return !path.startsWith("/api/") || path.startsWith("/api/admin/licenses");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        var status = licenses.status();
        if (status.required() && !status.valid()) {
            res.setStatus(403);
            res.setContentType("application/json");
            res.getWriter().write("{\"message\":\"Valid license required\"}");
            return;
        }
        chain.doFilter(req, res);
    }
}
