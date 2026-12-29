package ng.pssp.merchant.api;

public record ErrorResponse(Body error) {

    public record Body(String code, String message, String correlationId, boolean retryable) {
    }

    public static ErrorResponse of(ErrorCode code, String correlationId) {
        return new ErrorResponse(new Body(code.name(), code.message, correlationId, code.retryable));
    }
}
