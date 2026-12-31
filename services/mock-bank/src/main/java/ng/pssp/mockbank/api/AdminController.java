package ng.pssp.mockbank.api;

import jakarta.validation.Valid;
import java.util.List;
import ng.pssp.mockbank.BankProperties;
import ng.pssp.mockbank.ledger.LedgerRepository;
import ng.pssp.mockbank.ledger.LedgerSummary;
import ng.pssp.mockbank.profile.BehaviourProfile;
import ng.pssp.mockbank.profile.ProfileHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Simulation control; AdminTokenFilter guards every path here
@RestController
@RequestMapping("/v1/admin")
public class AdminController {

    private static final Logger log = LoggerFactory.getLogger(AdminController.class);

    private final ProfileHolder profiles;
    private final LedgerRepository ledger;
    private final BankProperties props;

    public AdminController(ProfileHolder profiles, LedgerRepository ledger, BankProperties props) {
        this.profiles = profiles;
        this.ledger = ledger;
        this.props = props;
    }

    @GetMapping("/profile")
    public BehaviourProfile profile() {
        return profiles.get();
    }

    @PutMapping("/profile")
    public BehaviourProfile setProfile(@Valid @RequestBody BehaviourProfile profile) {
        if (!profile.consistent()) {
            throw new BankException(BankError.INVALID_REQUEST);
        }
        profiles.set(profile);
        log.info("behaviour profile replaced bank_id={}", props.id());
        return profile;
    }

    @GetMapping("/ledger/summary")
    public List<LedgerSummary> summary() {
        return ledger.summary();
    }
}
