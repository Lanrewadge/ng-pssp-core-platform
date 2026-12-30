package ng.pssp.payment;

import static ng.pssp.payment.domain.PaymentStatus.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import ng.pssp.payment.domain.PaymentStatus;
import org.junit.jupiter.api.Test;

class PaymentStatusTest {

    @Test
    void finalStatusesNeverMove() {
        for (PaymentStatus f : new PaymentStatus[] {SUCCEEDED, DECLINED, FAILED, CANCELLED}) {
            assertThat(f.isFinal()).isTrue();
            assertThat(Arrays.stream(values()).noneMatch(f::canMoveTo)).as("%s has no next status", f).isTrue();
        }
        assertThat(RECONCILIATION_REQUIRED.isFinal()).isFalse();
    }

    @Test
    void cancellationOnlyBeforeSubmission() {
        assertThat(Arrays.stream(values()).filter(PaymentStatus::isCancellable)).containsExactlyInAnyOrder(PENDING, ROUTED);
    }

    @Test
    void unknownIsResolvedNeverGuessed() {
        assertThat(SUBMITTED.canMoveTo(UNKNOWN)).isTrue();
        assertThat(UNKNOWN.canMoveTo(DECLINED)).isFalse();
        assertThat(UNKNOWN.canMoveTo(CANCELLED)).isFalse();
        assertThat(UNKNOWN.canMoveTo(ROUTED)).as("no failover after a timeout").isFalse();
        assertThat(SUBMITTED.canMoveTo(ROUTED)).isFalse();
    }
}
