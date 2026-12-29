package ng.pssp.merchant.identity;

public class ClientAlreadyExistsException extends RuntimeException {

    public ClientAlreadyExistsException() {
        super("identity client already exists");
    }
}
