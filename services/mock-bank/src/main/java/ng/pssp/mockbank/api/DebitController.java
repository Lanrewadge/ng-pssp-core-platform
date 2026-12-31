package ng.pssp.mockbank.api;

import jakarta.validation.Valid;
import ng.pssp.mockbank.ledger.DebitRequest;
import ng.pssp.mockbank.ledger.DebitResult;
import ng.pssp.mockbank.ledger.DebitService;
import ng.pssp.mockbank.security.SignatureFilter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Requests reach here only after SignatureFilter has verified the client and signature
@RestController
@RequestMapping("/v1/debits")
public class DebitController {

    private final DebitService debits;

    public DebitController(DebitService debits) {
        this.debits = debits;
    }

    @PostMapping
    public DebitResult submit(@RequestHeader(SignatureFilter.CLIENT) String client, @Valid @RequestBody DebitRequest request) {
        return debits.submit(client, request);
    }

    @GetMapping("/{externalReference}")
    public DebitResult enquire(@RequestHeader(SignatureFilter.CLIENT) String client, @PathVariable String externalReference) {
        return debits.enquire(client, externalReference);
    }
}
