package ng.pssp.merchant.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import ng.pssp.merchant.domain.MerchantStatus;
import ng.pssp.merchant.domain.PaymentMethod;
import ng.pssp.merchant.domain.StatusChange;
import ng.pssp.merchant.service.MerchantAdminService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// Operator-only administration; callers need the operator realm role and the pssp-internal audience
@RestController
@Validated
@RequestMapping("/internal/v1/merchants")
public class AdminMerchantController {

    private static final String CODE = "^[A-Z][A-Z0-9_]{2,31}$";

    public record CreateRequest(
            @NotBlank @Pattern(regexp = CODE) String merchantCode,
            @NotBlank @Size(max = 200) String legalName,
            @NotBlank @Pattern(regexp = "^[A-Z]{2}$") String countryCode,
            @NotEmpty Set<@Pattern(regexp = "^[A-Z]{3}$") String> currencies,
            @NotEmpty Set<@NotNull PaymentMethod> paymentMethods,
            @Positive long maxAmountMinor) {
    }

    public record UpdateRequest(
            @Size(min = 1) Set<@Pattern(regexp = "^[A-Z]{3}$") String> currencies,
            @Size(min = 1) Set<@NotNull PaymentMethod> paymentMethods,
            @Positive Long maxAmountMinor) {
    }

    public record SuspendRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record Credentials(String clientId, String clientSecret) {
    }

    public record CreateResponse(AdminMerchantView merchant, Credentials credentials) {
    }

    public record Page(List<AdminMerchantView> items) {
    }

    private final MerchantAdminService service;

    public AdminMerchantController(MerchantAdminService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<CreateResponse> create(@Valid @RequestBody CreateRequest req, @AuthenticationPrincipal Jwt caller) {
        var created = service.create(new MerchantAdminService.NewMerchant(req.merchantCode(), req.legalName().trim(),
                req.countryCode(), req.currencies(), req.paymentMethods(), req.maxAmountMinor()), actor(caller));
        var body = new CreateResponse(AdminMerchantView.of(created.merchant()),
                new Credentials(created.merchant().keycloakClientId(), created.clientSecret()));
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(body);
    }

    @GetMapping
    public Page list(@RequestParam(required = false) MerchantStatus status,
                     @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
                     @RequestParam(defaultValue = "0") @Min(0) int offset) {
        return new Page(service.list(status, limit, offset).stream().map(AdminMerchantView::of).toList());
    }

    @GetMapping("/{code}")
    public AdminMerchantView get(@PathVariable @Pattern(regexp = CODE) String code) {
        return AdminMerchantView.of(service.get(code));
    }

    @GetMapping("/{code}/status-history")
    public List<StatusChange> history(@PathVariable @Pattern(regexp = CODE) String code) {
        return service.history(code);
    }

    @PatchMapping("/{code}")
    public AdminMerchantView update(@PathVariable @Pattern(regexp = CODE) String code, @Valid @RequestBody UpdateRequest req,
                                    @AuthenticationPrincipal Jwt caller) {
        return AdminMerchantView.of(service.updateSettings(code, req.currencies(), req.paymentMethods(), req.maxAmountMinor(), actor(caller)));
    }

    @PostMapping("/{code}/activate")
    public AdminMerchantView activate(@PathVariable @Pattern(regexp = CODE) String code, @AuthenticationPrincipal Jwt caller) {
        return AdminMerchantView.of(service.activate(code, actor(caller)));
    }

    @PostMapping("/{code}/suspend")
    public AdminMerchantView suspend(@PathVariable @Pattern(regexp = CODE) String code, @Valid @RequestBody SuspendRequest req,
                                     @AuthenticationPrincipal Jwt caller) {
        return AdminMerchantView.of(service.suspend(code, req.reason(), actor(caller)));
    }

    @PostMapping("/{code}/reactivate")
    public AdminMerchantView reactivate(@PathVariable @Pattern(regexp = CODE) String code, @AuthenticationPrincipal Jwt caller) {
        return AdminMerchantView.of(service.reactivate(code, actor(caller)));
    }

    private static String actor(Jwt caller) {
        return caller.getClaimAsString("azp");
    }
}
