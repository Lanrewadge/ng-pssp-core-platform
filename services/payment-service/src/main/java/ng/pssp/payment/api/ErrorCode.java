package ng.pssp.payment.api;

import org.springframework.http.HttpStatus;

// Subset of contracts/error-codes/errors.yaml used by this service
public enum ErrorCode {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, false, "The request is invalid."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, false, "Authentication is required."),
    FORBIDDEN(HttpStatus.FORBIDDEN, false, "You are not allowed to perform this operation."),
    NOT_FOUND(HttpStatus.NOT_FOUND, false, "The resource was not found."),
    MERCHANT_SUSPENDED(HttpStatus.FORBIDDEN, false, "The merchant account is suspended."),
    UNSUPPORTED_CURRENCY(HttpStatus.UNPROCESSABLE_CONTENT, false, "The currency is not supported for this merchant or payment method."),
    PAYMENT_METHOD_NOT_ALLOWED(HttpStatus.UNPROCESSABLE_CONTENT, false, "The payment method is not enabled for this merchant."),
    AMOUNT_ABOVE_LIMIT(HttpStatus.UNPROCESSABLE_CONTENT, false, "The amount is above the merchant's single payment limit."),
    IDEMPOTENCY_KEY_REQUIRED(HttpStatus.BAD_REQUEST, false, "An Idempotency-Key header is required."),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, false, "The idempotency key was used with a different request."),
    INVALID_STATE(HttpStatus.CONFLICT, false, "The payment is not in a state that allows this operation."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, true, "An unexpected error occurred.");

    final HttpStatus status;
    final boolean retryable;
    final String message;

    ErrorCode(HttpStatus status, boolean retryable, String message) {
        this.status = status;
        this.retryable = retryable;
        this.message = message;
    }
}
