package ng.pssp.mockbank.profile;

import java.util.concurrent.atomic.AtomicReference;
import ng.pssp.mockbank.BankProperties;
import org.springframework.stereotype.Component;

// The profile in force; starts from configuration and can be replaced at runtime for tests
@Component
public class ProfileHolder {

    private final AtomicReference<BehaviourProfile> current;

    public ProfileHolder(BankProperties props) {
        if (props.profile() == null || !props.profile().consistent()) {
            throw new IllegalStateException("bank.profile is missing or inconsistent");
        }
        this.current = new AtomicReference<>(props.profile());
    }

    public BehaviourProfile get() {
        return current.get();
    }

    public void set(BehaviourProfile profile) {
        current.set(profile);
    }
}
