package ng.pssp.merchant.api;

import ng.pssp.merchant.service.MerchantAdminService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

// The calling merchant, identified by its client id (azp); readable while suspended so history stays available
@RestController
public class MerchantSelfController {

    private final MerchantAdminService service;

    public MerchantSelfController(MerchantAdminService service) {
        this.service = service;
    }

    @GetMapping("/v1/merchants/me")
    public MerchantView me(@AuthenticationPrincipal Jwt caller) {
        String clientId = caller.getClaimAsString("azp");
        if (clientId == null) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return service.findByClientId(clientId).map(MerchantView::of).orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN));
    }
}
