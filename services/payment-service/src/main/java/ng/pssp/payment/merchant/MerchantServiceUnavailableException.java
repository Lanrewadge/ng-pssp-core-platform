package ng.pssp.payment.merchant;

public class MerchantServiceUnavailableException extends RuntimeException {

    public MerchantServiceUnavailableException(Throwable cause) {
        super("merchant-service unavailable", cause);
    }
}
