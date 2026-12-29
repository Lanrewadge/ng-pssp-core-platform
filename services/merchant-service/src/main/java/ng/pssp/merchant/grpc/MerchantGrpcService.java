package ng.pssp.merchant.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import ng.pssp.merchant.domain.Eligibility;
import ng.pssp.merchant.domain.Merchant;
import ng.pssp.merchant.persistence.MerchantRepository;
import ng.pssp.merchant.v1.CheckPaymentEligibilityRequest;
import ng.pssp.merchant.v1.CheckPaymentEligibilityResponse;
import ng.pssp.merchant.v1.GetMerchantRequest;
import ng.pssp.merchant.v1.GetMerchantResponse;
import ng.pssp.merchant.v1.IneligibilityReason;
import ng.pssp.merchant.v1.MerchantServiceGrpc;
import ng.pssp.merchant.v1.MerchantStatus;
import ng.pssp.merchant.v1.PaymentMethod;
import org.springframework.stereotype.Service;

@Service
public class MerchantGrpcService extends MerchantServiceGrpc.MerchantServiceImplBase {

    private final MerchantRepository merchants;

    public MerchantGrpcService(MerchantRepository merchants) {
        this.merchants = merchants;
    }

    @Override
    public void getMerchant(GetMerchantRequest req, StreamObserver<GetMerchantResponse> out) {
        if (req.getMerchantCode().isBlank()) {
            out.onError(Status.INVALID_ARGUMENT.withDescription("merchant_code is required").asRuntimeException());
            return;
        }
        merchants.findByCode(req.getMerchantCode()).ifPresentOrElse(m -> {
            out.onNext(GetMerchantResponse.newBuilder().setMerchant(toProto(m)).build());
            out.onCompleted();
        }, () -> out.onError(Status.NOT_FOUND.withDescription("merchant not found").asRuntimeException()));
    }

    @Override
    public void checkPaymentEligibility(CheckPaymentEligibilityRequest req, StreamObserver<CheckPaymentEligibilityResponse> out) {
        if (req.getMerchantCode().isBlank() || req.getAmountMinor() <= 0 || !req.getCurrency().matches("^[A-Z]{3}$")
                || req.getPaymentMethod() == PaymentMethod.PAYMENT_METHOD_UNSPECIFIED || req.getPaymentMethod() == PaymentMethod.UNRECOGNIZED) {
            out.onError(Status.INVALID_ARGUMENT.withDescription("merchant_code, positive amount_minor, currency and payment_method are required").asRuntimeException());
            return;
        }
        Eligibility e = Eligibility.check(merchants.findByCode(req.getMerchantCode()), req.getAmountMinor(), req.getCurrency(),
                ng.pssp.merchant.domain.PaymentMethod.valueOf(req.getPaymentMethod().name().substring("PAYMENT_METHOD_".length())));
        var resp = CheckPaymentEligibilityResponse.newBuilder().setEligible(e.eligible());
        if (e.reason() != null) {
            resp.setReason(IneligibilityReason.valueOf("INELIGIBILITY_REASON_" + e.reason().name()));
        }
        if (e.merchantId() != null) {
            resp.setMerchantId(e.merchantId().toString());
        }
        out.onNext(resp.build());
        out.onCompleted();
    }

    static ng.pssp.merchant.v1.Merchant toProto(Merchant m) {
        var b = ng.pssp.merchant.v1.Merchant.newBuilder()
                .setId(m.id().toString())
                .setMerchantCode(m.merchantCode())
                .setLegalName(m.legalName())
                .setCountryCode(m.countryCode())
                .setStatus(MerchantStatus.valueOf("MERCHANT_STATUS_" + m.status().name()))
                .addAllCurrencies(m.currencies())
                .setMaxAmountMinor(m.maxAmountMinor());
        m.paymentMethods().forEach(p -> b.addPaymentMethods(PaymentMethod.valueOf("PAYMENT_METHOD_" + p.name())));
        return b.build();
    }
}
