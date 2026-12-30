package ng.pssp.payment.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

// Idempotency keys are stored only as SHA-256 hashes
public final class Hashing {

    public static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] idempotencyKey(String key) {
        return sha256(key.getBytes(StandardCharsets.UTF_8));
    }

    private Hashing() {
    }
}
