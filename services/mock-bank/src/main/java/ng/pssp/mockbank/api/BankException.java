package ng.pssp.mockbank.api;

public class BankException extends RuntimeException {

    private final BankError error;

    public BankException(BankError error) {
        super(error.message());
        this.error = error;
    }

    public BankError error() {
        return error;
    }
}
