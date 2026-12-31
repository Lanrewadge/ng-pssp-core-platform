package ng.pssp.mockbank.ledger;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import ng.pssp.mockbank.BankProperties;
import ng.pssp.mockbank.api.BankError;
import ng.pssp.mockbank.api.BankException;
import ng.pssp.mockbank.profile.BehaviourProfile;
import ng.pssp.mockbank.profile.Decisions;
import ng.pssp.mockbank.profile.ProfileHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
public class DebitService {

    private static final Logger log = LoggerFactory.getLogger(DebitService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final LedgerRepository ledger;
    private final ProfileHolder profiles;
    private final BankProperties props;
    private final JsonMapper json;

    public DebitService(LedgerRepository ledger, ProfileHolder profiles, BankProperties props, JsonMapper json) {
        this.ledger = ledger;
        this.profiles = profiles;
        this.props = props;
        this.json = json;
    }

    public DebitResult submit(String clientId, DebitRequest req) {
        if (req.callbackUrl() != null && !allowedCallback(req.callbackUrl())) {
            throw new BankException(BankError.INVALID_REQUEST);
        }
        BehaviourProfile p = profiles.get();
        // Refused before anything is recorded: a definitive "not processed"
        if (Decisions.inOutage(p.outageWindows(), LocalTime.now(ZoneOffset.UTC)) || ThreadLocalRandom.current().nextDouble() < p.unavailableRate()) {
            log.info("debit refused: bank unavailable bank_id={}", props.id());
            throw new BankException(BankError.BANK_UNAVAILABLE);
        }
        Decisions.Outcome o = Decisions.decide(p, req.externalReference());
        pause(o.latencyMs());

        byte[] hash = sha256(json.writeValueAsBytes(req));
        int callbacks = req.callbackUrl() == null ? 0 : (o.duplicateCallback() ? 2 : 1);
        LedgerRepository.RecordResult r = ledger.record(new LedgerRepository.NewDebit(clientId, req, hash, o.succeeded(), o.declineCode(),
                bankReference(), callbacks, p.callbackDelayMs()));
        if (!r.created()) {
            if (!MessageDigest.isEqual(r.debit().requestHash(), hash) || !r.debit().clientId().equals(clientId)) {
                throw new BankException(BankError.REFERENCE_CONFLICT);
            }
            return r.debit().result();
        }
        log.info("debit processed bank_id={} debit_id={} status={}", props.id(), r.debit().id(), r.debit().result().status());
        if (o.timeoutAfterDebit()) {
            // Recorded and committed, then answered too late: the caller must resolve it by enquiry
            pause(p.hangMs());
        }
        return r.debit().result();
    }

    public DebitResult enquire(String clientId, String externalReference) {
        return ledger.find(externalReference)
                .filter(d -> d.clientId().equals(clientId))
                .map(LedgerRepository.Stored::result)
                .orElseThrow(() -> new BankException(BankError.DEBIT_NOT_FOUND));
    }

    private boolean allowedCallback(String url) {
        try {
            URI u = URI.create(url);
            return ("http".equals(u.getScheme()) || "https".equals(u.getScheme())) && u.getHost() != null
                    && props.callback().allowedHosts().contains(u.getHost().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private String bankReference() {
        byte[] b = new byte[10];
        RANDOM.nextBytes(b);
        return props.referencePrefix() + "-" + HexFormat.of().withUpperCase().formatHex(b);
    }

    private static void pause(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(Duration.ofMillis(ms));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
