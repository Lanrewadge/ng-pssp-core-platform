package ng.pssp.mockbank.profile;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;

// How this bank behaves; see BehaviourProfile in contracts/openapi/mockbank.v1.yaml
public record BehaviourProfile(
        @NotNull @DecimalMin("0") @DecimalMax("1") Double successRate,
        @NotNull @Valid Latency latency,
        @NotNull @DecimalMin("0") @DecimalMax("1") Double unavailableRate,
        List<@NotNull @Pattern(regexp = WINDOW) String> outageWindows,
        @NotNull @DecimalMin("0") @DecimalMax("1") Double timeoutAfterDebitRate,
        @NotNull @Min(0) @Max(300_000) Integer hangMs,
        @NotNull @Min(0) @Max(600_000) Integer callbackDelayMs,
        @NotNull @DecimalMin("0") @DecimalMax("1") Double duplicateCallbackRate,
        @NotNull Long seed) {

    static final String WINDOW = "^([01][0-9]|2[0-3]):[0-5][0-9]-([01][0-9]|2[0-3]):[0-5][0-9]$";

    public record Latency(@NotNull @Min(0) Integer minMs, @NotNull @Min(0) Integer medianMs, @NotNull @Min(0) @Max(120_000) Integer maxMs) {
    }

    public BehaviourProfile {
        outageWindows = outageWindows == null ? List.of() : List.copyOf(outageWindows);
    }

    // Rules the annotations cannot express
    public boolean consistent() {
        return latency != null && latency.minMs() != null && latency.medianMs() != null && latency.maxMs() != null
                && latency.minMs() <= latency.medianMs() && latency.medianMs() <= latency.maxMs()
                && outageWindows.stream().allMatch(w -> w != null && w.matches(WINDOW));
    }
}
