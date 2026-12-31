package ng.pssp.mockbank.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import ng.pssp.mockbank.BankProperties;
import ng.pssp.mockbank.api.BankError;
import ng.pssp.mockbank.api.ErrorResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

// Debit endpoints accept only requests signed by the known client within the clock tolerance
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SignatureFilter extends OncePerRequestFilter {

    public static final String CLIENT = "X-Bank-Client";
    public static final String TIMESTAMP = "X-Bank-Timestamp";
    public static final String SIGNATURE = "X-Bank-Signature";
    static final long TOLERANCE_SECONDS = 300;
    private static final int MAX_BODY = 16 * 1024;

    private final BankProperties props;
    private final JsonMapper json;

    public SignatureFilter(BankProperties props, JsonMapper json) {
        this.props = props;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/v1/debits");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
        String timestamp = request.getHeader(TIMESTAMP);
        if (body.length > MAX_BODY || !props.clientId().equals(request.getHeader(CLIENT)) || !fresh(timestamp)
                || !Signatures.matches(props.clientSecret(), request.getHeader(SIGNATURE), timestamp, request.getMethod(),
                request.getRequestURI(), new String(body, StandardCharsets.UTF_8))) {
            ErrorWriter.write(response, json, BankError.UNAUTHORIZED);
            return;
        }
        chain.doFilter(new CachedBodyRequest(request, body), response);
    }

    private static boolean fresh(String timestamp) {
        try {
            return Math.abs(Instant.now().getEpochSecond() - Long.parseLong(timestamp)) <= TOLERANCE_SECONDS;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static final class ErrorWriter {

        static void write(HttpServletResponse response, JsonMapper json, BankError error) throws IOException {
            response.setStatus(error.status().value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            json.writeValue(response.getOutputStream(), ErrorResponse.of(error));
        }

        private ErrorWriter() {
        }
    }
}
