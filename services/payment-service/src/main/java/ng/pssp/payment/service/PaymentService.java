package ng.pssp.payment.service;

import java.security.MessageDigest;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import ng.pssp.payment.api.ApiException;
import ng.pssp.payment.api.CorrelationIdFilter;
import ng.pssp.payment.api.CreatePaymentRequest;
import ng.pssp.payment.api.ErrorCode;
import ng.pssp.payment.domain.Currency;
import ng.pssp.payment.domain.Hashing;
import ng.pssp.payment.domain.IllegalTransitionException;
import ng.pssp.payment.domain.Payment;
import ng.pssp.payment.domain.PaymentEvent;
import ng.pssp.payment.merchant.MerchantDirectory;
import ng.pssp.payment.merchant.MerchantEligibility;
import ng.pssp.payment.merchant.MerchantServiceUnavailableException;
import ng.pssp.payment.persistence.NewPayment;
import ng.pssp.payment.persistence.PaymentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    static final String MERCHANT_CANCEL_REASON = "cancelled by merchant";

    private final PaymentRepository payments;
    private final MerchantDirectory merchants;
    private final JsonMapper json;

    public PaymentService(PaymentRepository payments, MerchantDirectory merchants, JsonMapper json) {
        this.payments = payments;
        this.merchants = merchants;
        this.json = json;
    }

    public record CreateResult(Payment payment, boolean replayed) {
    }

    public CreateResult create(String merchantCode, String idempotencyKey, CreatePaymentRequest req) {
        byte[] keyHash = Hashing.idempotencyKey(idempotencyKey);
        byte[] requestHash = Hashing.sha256(json.writeValueAsBytes(req.canonical()));

        Optional<PaymentRepository.Stored> earlier = payments.findByIdempotencyKey(merchantCode, keyHash);
        if (earlier.isPresent()) {
            return replay(earlier.get(), requestHash);
        }
        if (!payments.currencyExists(req.currency())) {
            throw new ApiException(ErrorCode.UNSUPPORTED_CURRENCY);
        }
        UUID merchantId = eligibleMerchant(merchantCode, req);

        NewPayment p = new NewPayment(merchantId, merchantCode, req.merchantReference(), req.amount(), req.currency(),
                req.paymentMethod(), req.customer().reference(), req.customer().email(), req.customer().country(),
                req.description(), req.returnUrl(),
                req.metadata() == null ? "{}" : json.writeValueAsString(req.canonical().metadata()), keyHash, requestHash);
        PaymentRepository.InsertResult result;
        try {
            result = payments.insertOnce(p, CorrelationIdFilter.current());
        } catch (DuplicateKeyException e) {
            result = new PaymentRepository.InsertResult(payments.findByIdempotencyKey(merchantCode, keyHash).orElseThrow(), false);
        }
        if (!result.created()) {
            return replay(result.stored(), requestHash);
        }
        Payment created = result.stored().payment();
        log.info("payment accepted payment_id={} merchant_id={}", created.id(), created.merchantId());
        return new CreateResult(created, false);
    }

    public Payment get(UUID id, String merchantCode) {
        return payments.findForMerchant(id, merchantCode).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    public List<PaymentEvent> events(UUID id, String merchantCode) {
        get(id, merchantCode);
        return payments.events(id);
    }

    public Payment cancel(UUID id, String merchantCode) {
        try {
            Payment p = payments.cancel(id, merchantCode, CorrelationIdFilter.current(), MERCHANT_CANCEL_REASON)
                    .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
            log.info("payment cancel requested payment_id={} status={}", p.id(), p.status());
            return p;
        } catch (IllegalTransitionException e) {
            throw new ApiException(ErrorCode.INVALID_STATE);
        }
    }

    public List<Currency> currencies() {
        return payments.currencies();
    }

    private static CreateResult replay(PaymentRepository.Stored earlier, byte[] requestHash) {
        if (!MessageDigest.isEqual(earlier.requestHash(), requestHash)) {
            throw new ApiException(ErrorCode.IDEMPOTENCY_CONFLICT);
        }
        return new CreateResult(earlier.payment().asCreated(), true);
    }

    private UUID eligibleMerchant(String merchantCode, CreatePaymentRequest req) {
        MerchantEligibility e;
        try {
            e = merchants.check(merchantCode, req.amount(), req.currency(), req.paymentMethod());
        } catch (MerchantServiceUnavailableException ex) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        if (e.eligible() && e.merchantId() != null) {
            return e.merchantId();
        }
        if (e.eligible() || e.reason() == null) {
            log.warn("merchant-service returned an incomplete eligibility answer");
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        throw new ApiException(switch (e.reason()) {
            case MERCHANT_SUSPENDED -> ErrorCode.MERCHANT_SUSPENDED;
            case MERCHANT_NOT_FOUND, MERCHANT_NOT_ACTIVE -> ErrorCode.FORBIDDEN;
            case CURRENCY_NOT_ALLOWED -> ErrorCode.UNSUPPORTED_CURRENCY;
            case METHOD_NOT_ALLOWED -> ErrorCode.PAYMENT_METHOD_NOT_ALLOWED;
            case AMOUNT_ABOVE_LIMIT -> ErrorCode.AMOUNT_ABOVE_LIMIT;
        });
    }
}
