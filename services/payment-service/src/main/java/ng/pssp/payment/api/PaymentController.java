package ng.pssp.payment.api;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import ng.pssp.payment.domain.Currency;
import ng.pssp.payment.security.MerchantIdentity;
import ng.pssp.payment.service.PaymentService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
public class PaymentController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final PaymentService payments;

    public PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @PostMapping("/payments")
    public ResponseEntity<PaymentView> create(@AuthenticationPrincipal Jwt jwt,
                                              @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key,
                                              @Valid @RequestBody CreatePaymentRequest body) {
        String merchant = merchant(jwt);
        requireKey(key);
        PaymentService.CreateResult result = payments.create(merchant, key, body);
        PaymentView view = PaymentView.from(result.payment());
        if (result.replayed()) {
            return ResponseEntity.ok().header("Idempotent-Replayed", "true").body(view);
        }
        return ResponseEntity.accepted().location(URI.create(view.links().self())).body(view);
    }

    @GetMapping("/payments/{id}")
    public PaymentView get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return PaymentView.from(payments.get(id, merchant(jwt)));
    }

    @GetMapping("/payments/{id}/events")
    public List<PaymentEventView> events(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return payments.events(id, merchant(jwt)).stream().map(PaymentEventView::from).toList();
    }

    @PostMapping("/payments/{id}/cancel")
    public PaymentView cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                              @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key) {
        String merchant = merchant(jwt);
        requireKey(key);
        return PaymentView.from(payments.cancel(id, merchant));
    }

    @GetMapping("/currencies")
    public List<Currency> currencies() {
        return payments.currencies();
    }

    private static String merchant(Jwt jwt) {
        return MerchantIdentity.merchantCode(jwt).orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN));
    }

    private static void requireKey(String key) {
        if (key == null || key.isBlank()) {
            throw new ApiException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED);
        }
        if (key.length() < 8 || key.length() > 255) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }
}
