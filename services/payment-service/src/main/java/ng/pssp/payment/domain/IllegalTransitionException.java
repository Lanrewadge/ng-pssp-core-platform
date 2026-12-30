package ng.pssp.payment.domain;

public class IllegalTransitionException extends RuntimeException {

    public IllegalTransitionException(PaymentStatus from, PaymentStatus to) {
        super("payment cannot move from " + from + " to " + to);
    }
}
