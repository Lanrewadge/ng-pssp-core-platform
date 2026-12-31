package ng.pssp.mockbank.profile;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalTime;
import java.util.List;
import java.util.SplittableRandom;

// Same seed and reference always give the same outcome, so a scenario can be replayed exactly
public final class Decisions {

    public record Outcome(boolean succeeded, String declineCode, boolean timeoutAfterDebit, boolean duplicateCallback, long latencyMs) {
    }

    public static Outcome decide(BehaviourProfile p, String externalReference) {
        SplittableRandom r = new SplittableRandom(p.seed() ^ hash(externalReference));
        boolean succeeded = r.nextDouble() < p.successRate();
        boolean timeout = r.nextDouble() < p.timeoutAfterDebitRate();
        boolean duplicate = r.nextDouble() < p.duplicateCallbackRate();
        long latency = latency(p.latency(), r.nextGaussian());
        String declineCode = succeeded ? null : (r.nextDouble() < 0.7 ? "INSUFFICIENT_FUNDS" : "DO_NOT_HONOUR");
        return new Outcome(succeeded, declineCode, timeout, duplicate, latency);
    }

    // Log-normal around the median, clamped to [min, max]
    static long latency(BehaviourProfile.Latency l, double gaussian) {
        if (l.medianMs() == 0) {
            return l.minMs();
        }
        double v = l.medianMs() * Math.exp(0.6 * gaussian);
        return Math.round(Math.min(l.maxMs(), Math.max(l.minMs(), v)));
    }

    // Windows are daily UTC "HH:mm-HH:mm"; a window may cross midnight
    public static boolean inOutage(List<String> windows, LocalTime now) {
        for (String w : windows) {
            LocalTime start = LocalTime.parse(w.substring(0, 5));
            LocalTime end = LocalTime.parse(w.substring(6, 11));
            boolean inside = start.isBefore(end) || start.equals(end)
                    ? !now.isBefore(start) && now.isBefore(end)
                    : !now.isBefore(start) || now.isBefore(end);
            if (inside) {
                return true;
            }
        }
        return false;
    }

    private static long hash(String s) {
        try {
            return ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Decisions() {
    }
}
