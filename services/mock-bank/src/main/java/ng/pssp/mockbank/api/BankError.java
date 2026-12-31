package ng.pssp.mockbank.api;

import org.springframework.http.HttpStatus;

// The bank's own error codes (ErrorResponse in contracts/openapi/mockbank.v1.yaml)
public enum BankError {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "The request is invalid."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "The request is not signed by a known client."),
    REFERENCE_CONFLICT(HttpStatus.CONFLICT, "The external reference was used with a different request."),
    DEBIT_NOT_FOUND(HttpStatus.NOT_FOUND, "No debit with this reference was processed."),
    BANK_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "The bank is unavailable; the debit was not processed."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred.");

    private final HttpStatus status;
    private final String message;

    BankError(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus status() {
        return status;
    }

    public String message() {
        return message;
    }
}
