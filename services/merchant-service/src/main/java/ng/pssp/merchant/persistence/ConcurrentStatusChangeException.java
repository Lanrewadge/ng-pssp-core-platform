package ng.pssp.merchant.persistence;

public class ConcurrentStatusChangeException extends RuntimeException {

    public ConcurrentStatusChangeException() {
        super("merchant status changed concurrently");
    }
}
