package ng.pssp.payment;

import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.Base64;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import ng.pssp.merchant.v1.CheckPaymentEligibilityRequest;
import ng.pssp.merchant.v1.CheckPaymentEligibilityResponse;
import ng.pssp.merchant.v1.IneligibilityReason;
import ng.pssp.merchant.v1.MerchantServiceGrpc;
import ng.pssp.merchant.v1.PaymentMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// Stands in for merchant-service: DEMO_A is active (NGN/USD, card/bank transfer, limit 500000000), DEMO_B is suspended
final class FakeMerchantService extends MerchantServiceGrpc.MerchantServiceImplBase {

    static final String DEMO_A_ID = "0b6f6a2e-5d1c-4c34-9d8e-7a1f00000001";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    final Queue<String> callers = new ConcurrentLinkedQueue<>();

    @Override
    public void checkPaymentEligibility(CheckPaymentEligibilityRequest req, StreamObserver<CheckPaymentEligibilityResponse> out) {
        var resp = CheckPaymentEligibilityResponse.newBuilder();
        switch (req.getMerchantCode()) {
            case "DEMO_A" -> {
                resp.setMerchantId(DEMO_A_ID);
                if (!Set.of("NGN", "USD").contains(req.getCurrency())) {
                    resp.setReason(IneligibilityReason.INELIGIBILITY_REASON_CURRENCY_NOT_ALLOWED);
                } else if (!Set.of(PaymentMethod.PAYMENT_METHOD_CARD, PaymentMethod.PAYMENT_METHOD_BANK_TRANSFER).contains(req.getPaymentMethod())) {
                    resp.setReason(IneligibilityReason.INELIGIBILITY_REASON_METHOD_NOT_ALLOWED);
                } else if (req.getAmountMinor() > 500_000_000L) {
                    resp.setReason(IneligibilityReason.INELIGIBILITY_REASON_AMOUNT_ABOVE_LIMIT);
                } else {
                    resp.setEligible(true);
                }
            }
            case "DEMO_B" -> resp.setMerchantId("0b6f6a2e-5d1c-4c34-9d8e-7a1f00000002")
                    .setReason(IneligibilityReason.INELIGIBILITY_REASON_MERCHANT_SUSPENDED);
            default -> resp.setReason(IneligibilityReason.INELIGIBILITY_REASON_MERCHANT_NOT_FOUND);
        }
        out.onNext(resp.build());
        out.onCompleted();
    }

    // Same rule as merchant-service: only callers with the pssp-service role and the pssp-internal audience
    final ServerInterceptor auth = new ServerInterceptor() {
        @Override
        public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
            String header = headers.get(AUTHORIZATION);
            if (header == null || !header.startsWith("Bearer ")) {
                call.close(Status.UNAUTHENTICATED, new Metadata());
                return new ServerCall.Listener<>() {
                };
            }
            JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(header.substring(7).split("\\.")[1]));
            String roles = String.valueOf(claims.get("roles"));
            if (!roles.contains("\"pssp-service\"") || !String.valueOf(claims.get("aud")).contains("pssp-internal")) {
                call.close(Status.PERMISSION_DENIED, new Metadata());
                return new ServerCall.Listener<>() {
                };
            }
            callers.add(claims.get("azp").asString());
            return next.startCall(call, headers);
        }
    };
}
