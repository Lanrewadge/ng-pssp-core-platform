package ng.pssp.payment.merchant;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import ng.pssp.merchant.v1.CheckPaymentEligibilityRequest;
import ng.pssp.merchant.v1.CheckPaymentEligibilityResponse;
import ng.pssp.merchant.v1.IneligibilityReason;
import ng.pssp.merchant.v1.MerchantServiceGrpc;
import ng.pssp.payment.domain.PaymentMethod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

// gRPC client for merchant.v1, authenticated with payment-service's own token
@Component
public class MerchantDirectory implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(MerchantDirectory.class);
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final ManagedChannel channel;
    private final ServiceTokenProvider tokens;
    private final Duration deadline;

    public MerchantDirectory(MerchantServiceProperties props, ServiceTokenProvider tokens) {
        this.channel = ManagedChannelBuilder.forTarget(props.target()).usePlaintext().build();
        this.tokens = tokens;
        this.deadline = props.deadline();
    }

    public MerchantEligibility check(String merchantCode, long amountMinor, String currency, PaymentMethod method) {
        CheckPaymentEligibilityResponse r;
        try {
            Metadata md = new Metadata();
            md.put(AUTHORIZATION, "Bearer " + tokens.token());
            r = MerchantServiceGrpc.newBlockingStub(channel)
                    .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(md))
                    .withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
                    .checkPaymentEligibility(CheckPaymentEligibilityRequest.newBuilder()
                            .setMerchantCode(merchantCode)
                            .setAmountMinor(amountMinor)
                            .setCurrency(currency)
                            .setPaymentMethod(ng.pssp.merchant.v1.PaymentMethod.valueOf("PAYMENT_METHOD_" + method.name()))
                            .build());
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.UNAUTHENTICATED) {
                tokens.invalidate();
            }
            log.warn("merchant-service eligibility call failed grpc_status={}", e.getStatus().getCode());
            throw new MerchantServiceUnavailableException(e);
        } catch (RestClientException | IllegalStateException e) {
            log.warn("service token request failed type={}", e.getClass().getName());
            throw new MerchantServiceUnavailableException(e);
        }
        return new MerchantEligibility(r.getEligible(), reason(r.getReason()),
                r.getMerchantId().isEmpty() ? null : UUID.fromString(r.getMerchantId()));
    }

    private static MerchantEligibility.Reason reason(IneligibilityReason reason) {
        if (reason == IneligibilityReason.INELIGIBILITY_REASON_UNSPECIFIED || reason == IneligibilityReason.UNRECOGNIZED) {
            return null;
        }
        return MerchantEligibility.Reason.valueOf(reason.name().substring("INELIGIBILITY_REASON_".length()));
    }

    @Override
    public void destroy() throws InterruptedException {
        channel.shutdown().awaitTermination(5, TimeUnit.SECONDS);
    }
}
