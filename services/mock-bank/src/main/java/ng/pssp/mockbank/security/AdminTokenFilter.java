package ng.pssp.mockbank.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import ng.pssp.mockbank.BankProperties;
import ng.pssp.mockbank.api.BankError;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

// Simulation control needs the admin token; with no token configured it is closed
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class AdminTokenFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Admin-Token";

    private final BankProperties props;
    private final JsonMapper json;

    public AdminTokenFilter(BankProperties props, JsonMapper json) {
        this.props = props;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/v1/admin");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!Signatures.sameSecret(props.adminToken(), request.getHeader(HEADER))) {
            SignatureFilter.ErrorWriter.write(response, json, BankError.UNAUTHORIZED);
            return;
        }
        chain.doFilter(request, response);
    }
}
