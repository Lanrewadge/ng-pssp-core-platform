package ng.pssp.payment.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

// Mirrors payment_transition_allowed() in V1__payments.sql; PaymentSchemaIT checks every pair against the database
public enum PaymentStatus {
    PENDING, ROUTED, SUBMITTED, UNKNOWN, SUCCEEDED, DECLINED, FAILED, CANCELLED, RECONCILIATION_REQUIRED;

    private static final Map<PaymentStatus, Set<PaymentStatus>> NEXT = new EnumMap<>(PaymentStatus.class);

    static {
        for (PaymentStatus s : values()) {
            NEXT.put(s, EnumSet.noneOf(PaymentStatus.class));
        }
        NEXT.put(PENDING, EnumSet.of(ROUTED, FAILED, CANCELLED));
        NEXT.put(ROUTED, EnumSet.of(SUBMITTED, CANCELLED));
        NEXT.put(SUBMITTED, EnumSet.of(SUCCEEDED, DECLINED, UNKNOWN));
        NEXT.put(UNKNOWN, EnumSet.of(SUCCEEDED, FAILED, RECONCILIATION_REQUIRED));
    }

    public boolean canMoveTo(PaymentStatus next) {
        return NEXT.get(this).contains(next);
    }

    public boolean isFinal() {
        return this == SUCCEEDED || this == DECLINED || this == FAILED || this == CANCELLED;
    }

    // Cancellation is allowed only before anything was sent to a provider
    public boolean isCancellable() {
        return canMoveTo(CANCELLED);
    }
}
