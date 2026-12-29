package ng.pssp.merchant.service;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import ng.pssp.merchant.api.ApiException;
import ng.pssp.merchant.api.ErrorCode;
import ng.pssp.merchant.domain.Merchant;
import ng.pssp.merchant.domain.MerchantStatus;
import ng.pssp.merchant.domain.PaymentMethod;
import ng.pssp.merchant.domain.StatusChange;
import ng.pssp.merchant.identity.ClientAlreadyExistsException;
import ng.pssp.merchant.identity.KeycloakAdminClient;
import ng.pssp.merchant.identity.MerchantClientReconciler;
import ng.pssp.merchant.persistence.ConcurrentStatusChangeException;
import ng.pssp.merchant.persistence.MerchantRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class MerchantAdminService {

    public record NewMerchant(String merchantCode, String legalName, String countryCode, Set<String> currencies,
                              Set<PaymentMethod> paymentMethods, long maxAmountMinor) {
    }

    public record Created(Merchant merchant, String clientSecret) {
    }

    private static final Logger log = LoggerFactory.getLogger(MerchantAdminService.class);

    private final MerchantRepository merchants;
    private final KeycloakAdminClient keycloak;
    private final MerchantClientReconciler reconciler;

    public MerchantAdminService(MerchantRepository merchants, KeycloakAdminClient keycloak, MerchantClientReconciler reconciler) {
        this.merchants = merchants;
        this.keycloak = keycloak;
        this.reconciler = reconciler;
    }

    public Created create(NewMerchant cmd, String actor) {
        if (merchants.existsByCode(cmd.merchantCode())) {
            throw new ApiException(ErrorCode.MERCHANT_ALREADY_EXISTS);
        }
        requireKnownCurrencies(cmd.currencies());
        String clientId = Merchant.clientIdFor(cmd.merchantCode());
        Merchant merchant = new Merchant(UUID.randomUUID(), cmd.merchantCode(), cmd.legalName(), cmd.countryCode(),
                MerchantStatus.PENDING, new TreeSet<>(cmd.currencies()), new TreeSet<>(cmd.paymentMethods()),
                cmd.maxAmountMinor(), clientId);
        String secret;
        try {
            secret = keycloak.createMerchantClient(clientId, cmd.legalName(), false);
        } catch (ClientAlreadyExistsException e) {
            throw new ApiException(ErrorCode.MERCHANT_ALREADY_EXISTS);
        }
        try {
            merchants.insert(merchant, actor);
        } catch (RuntimeException e) {
            keycloak.findClient(clientId).ifPresent(c -> keycloak.deleteClient(c.id()));
            throw e;
        }
        log.info("merchant created merchant_id={} actor={}", merchant.id(), actor);
        return new Created(merchant, secret);
    }

    public Merchant get(String merchantCode) {
        return merchants.findByCode(merchantCode).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    public Optional<Merchant> findByClientId(String clientId) {
        return merchants.findByClientId(clientId);
    }

    public List<Merchant> list(MerchantStatus status, int limit, int offset) {
        return merchants.list(status, limit, offset);
    }

    public List<StatusChange> history(String merchantCode) {
        return merchants.statusHistory(get(merchantCode).id());
    }

    public Merchant activate(String merchantCode, String actor) {
        return transition(merchantCode, MerchantStatus.PENDING, MerchantStatus.ACTIVE, null, actor);
    }

    public Merchant suspend(String merchantCode, String reason, String actor) {
        return transition(merchantCode, MerchantStatus.ACTIVE, MerchantStatus.SUSPENDED, reason, actor);
    }

    public Merchant reactivate(String merchantCode, String actor) {
        return transition(merchantCode, MerchantStatus.SUSPENDED, MerchantStatus.ACTIVE, null, actor);
    }

    public Merchant updateSettings(String merchantCode, Set<String> currencies, Set<PaymentMethod> methods, Long maxAmountMinor, String actor) {
        Merchant m = get(merchantCode);
        if (currencies != null) {
            requireKnownCurrencies(currencies);
        }
        merchants.updateSettings(m.id(), currencies, methods, maxAmountMinor, actor);
        log.info("merchant settings updated merchant_id={} actor={}", m.id(), actor);
        return get(merchantCode);
    }

    private Merchant transition(String merchantCode, MerchantStatus from, MerchantStatus to, String reason, String actor) {
        Merchant m = get(merchantCode);
        if (m.status() != from) {
            throw new ApiException(ErrorCode.INVALID_STATE);
        }
        try {
            merchants.changeStatus(m.id(), from, to, reason, actor);
        } catch (ConcurrentStatusChangeException e) {
            throw new ApiException(ErrorCode.INVALID_STATE);
        }
        log.info("merchant status changed merchant_id={} from={} to={} actor={}", m.id(), from, to, actor);
        Merchant updated = get(merchantCode);
        reconciler.reconcile(updated);
        return updated;
    }

    private void requireKnownCurrencies(Set<String> currencies) {
        if (!merchants.knownCurrencies().containsAll(currencies)) {
            throw new ApiException(ErrorCode.UNSUPPORTED_CURRENCY);
        }
    }
}
