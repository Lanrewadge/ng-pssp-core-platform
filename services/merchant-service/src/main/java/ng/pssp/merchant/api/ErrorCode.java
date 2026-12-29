package ng.pssp.merchant.api;

import org.springframework.http.HttpStatus;

// Subset of contracts/error-codes/errors.yaml used by this service
public enum ErrorCode {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, false, "The request is invalid."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, false, "Authentication is required."),
    FORBIDDEN(HttpStatus.FORBIDDEN, false, "You are not allowed to perform this operation."),
    NOT_FOUND(HttpStatus.NOT_FOUND, false, "The resource was not found."),
    UNSUPPORTED_CURRENCY(HttpStatus.UNPROCESSABLE_CONTENT, false, "The currency is not supported for this merchant or payment method."),
    INVALID_STATE(HttpStatus.CONFLICT, false, "The resource is not in a state that allows this operation."),
    MERCHANT_ALREADY_EXISTS(HttpStatus.CONFLICT, false, "A merchant with this code already exists."),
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
