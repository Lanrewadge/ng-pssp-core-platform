package ng.pssp.mockbank;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalTime;
import java.util.List;
import ng.pssp.mockbank.profile.BehaviourProfile;
import ng.pssp.mockbank.profile.Decisions;
import org.junit.jupiter.api.Test;

class DecisionsTest {

    static BehaviourProfile profile(double success, long seed) {
        return new BehaviourProfile(success, new BehaviourProfile.Latency(50, 300, 1000), 0.0, List.of(), 0.0, 0, 0, 0.0, seed);
    }

    @Test
    void sameSeedAndReferenceGiveTheSameOutcome() {
        var p = profile(0.5, 7);
        for (int i = 0; i < 50; i++) {
            assertThat(Decisions.decide(p, "PSSP-ref-" + i)).isEqualTo(Decisions.decide(p, "PSSP-ref-" + i));
        }
    }

    @Test
    void ratesAreRespected() {
        int ok = 0;
        for (int i = 0; i < 2000; i++) {
            if (Decisions.decide(profile(0.8, 1), "PSSP-ref-" + i).succeeded()) {
                ok++;
            }
        }
        assertThat(ok).isBetween(1500, 1700);
        assertThat(Decisions.decide(profile(1.0, 1), "PSSP-ref-x").succeeded()).isTrue();
        var declined = Decisions.decide(profile(0.0, 1), "PSSP-ref-x");
        assertThat(declined.succeeded()).isFalse();
        assertThat(declined.declineCode()).isIn("INSUFFICIENT_FUNDS", "DO_NOT_HONOUR");
    }

    @Test
    void latencyStaysWithinBounds() {
        for (int i = 0; i < 500; i++) {
            assertThat(Decisions.decide(profile(1.0, i), "PSSP-ref-" + i).latencyMs()).isBetween(50L, 1000L);
        }
    }

    @Test
    void outageWindowsIncludingOvernight() {
        assertThat(Decisions.inOutage(List.of("02:00-02:30"), LocalTime.of(2, 15))).isTrue();
        assertThat(Decisions.inOutage(List.of("02:00-02:30"), LocalTime.of(2, 30))).isFalse();
        assertThat(Decisions.inOutage(List.of("23:00-01:00"), LocalTime.of(0, 30))).isTrue();
        assertThat(Decisions.inOutage(List.of("23:00-01:00"), LocalTime.of(12, 0))).isFalse();
        assertThat(Decisions.inOutage(List.of(), LocalTime.NOON)).isFalse();
    }

    @Test
    void inconsistentProfilesAreDetected() {
        assertThat(profile(1, 1).consistent()).isTrue();
        var badLatency = new BehaviourProfile(1.0, new BehaviourProfile.Latency(500, 100, 1000), 0.0, List.of(), 0.0, 0, 0, 0.0, 1L);
        assertThat(badLatency.consistent()).isFalse();
        var badWindow = new BehaviourProfile(1.0, new BehaviourProfile.Latency(0, 0, 0), 0.0, List.of("25:00-26:00"), 0.0, 0, 0, 0.0, 1L);
        assertThat(badWindow.consistent()).isFalse();
    }
}
