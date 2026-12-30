package ng.pssp.payment.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.TreeMap;
import ng.pssp.payment.domain.PaymentMethod;

// Matches CreatePaymentRequest in contracts/openapi/payments.v1.yaml; unknown fields are rejected
public record CreatePaymentRequest(
        @NotBlank @Size(max = 100) String merchantReference,
        @NotNull @Positive Long amount,
        @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
        @NotNull PaymentMethod paymentMethod,
        @NotNull @Valid Customer customer,
        @Size(max = 500) String description,
        @Size(max = 2000) @Pattern(regexp = "^https?://\\S+$") String returnUrl,
        @Size(max = 20) Map<@NotBlank @Size(max = 64) String, @NotNull @Size(max = 500) String> metadata) {

    public record Customer(
            @NotBlank @Size(max = 100) String reference,
            @Email @Size(max = 254) String email,
            @Pattern(regexp = "^[A-Z]{2}$") String country) {
    }

    // Same request, same bytes: metadata order does not change the request hash
    public CreatePaymentRequest canonical() {
        return new CreatePaymentRequest(merchantReference, amount, currency, paymentMethod, customer, description, returnUrl,
                metadata == null ? null : new TreeMap<>(metadata));
    }
}
