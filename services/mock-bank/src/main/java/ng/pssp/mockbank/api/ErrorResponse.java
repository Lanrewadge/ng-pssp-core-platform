package ng.pssp.mockbank.api;

public record ErrorResponse(Body error) {

    public record Body(String code, String message) {
    }

    public static ErrorResponse of(BankError e) {
        return new ErrorResponse(new Body(e.name(), e.message()));
    }
}
