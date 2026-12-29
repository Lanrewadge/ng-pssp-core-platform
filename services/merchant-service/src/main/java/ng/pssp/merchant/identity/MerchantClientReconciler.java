package ng.pssp.merchant.identity;

import ng.pssp.merchant.domain.Merchant;
import ng.pssp.merchant.domain.MerchantStatus;
import ng.pssp.merchant.persistence.MerchantRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Keeps each merchant's Keycloak client enabled only while the merchant is ACTIVE
@Component
public class MerchantClientReconciler {

    private static final Logger log = LoggerFactory.getLogger(MerchantClientReconciler.class);
    private static final int PAGE = 500;

    private final MerchantRepository merchants;
    private final KeycloakAdminClient keycloak;

    public MerchantClientReconciler(MerchantRepository merchants, KeycloakAdminClient keycloak) {
        this.merchants = merchants;
        this.keycloak = keycloak;
    }

    @Scheduled(fixedDelayString = "${pssp.keycloak.reconcile-interval}", initialDelayString = "${pssp.keycloak.reconcile-interval}")
    public void reconcileAll() {
        for (int offset = 0; ; offset += PAGE) {
            var page = merchants.list(null, PAGE, offset);
            page.forEach(this::reconcile);
            if (page.size() < PAGE) {
                return;
            }
        }
    }

    public void reconcile(Merchant m) {
        boolean wanted = m.status() == MerchantStatus.ACTIVE;
        try {
            keycloak.findClient(m.keycloakClientId()).ifPresentOrElse(c -> {
                if (c.enabled() != wanted) {
                    keycloak.setEnabled(c, wanted);
                    log.info("identity client reconciled merchant_id={} enabled={}", m.id(), wanted);
                }
            }, () -> log.warn("identity client missing merchant_id={}", m.id()));
        } catch (RuntimeException e) {
            log.warn("identity client reconcile failed merchant_id={} error={}", m.id(), e.getClass().getSimpleName());
        }
    }
}
