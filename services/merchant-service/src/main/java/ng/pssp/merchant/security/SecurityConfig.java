package ng.pssp.merchant.security;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import ng.pssp.merchant.api.CorrelationIdFilter;
import ng.pssp.merchant.api.ErrorCode;
import ng.pssp.merchant.api.ErrorResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import tools.jackson.databind.json.JsonMapper;

@Configuration
public class SecurityConfig {

    @Bean
    JwtDecoder jwtDecoder(SecurityProperties props) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(props.jwkSetUri()).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(props.issuer()),
                jwt -> jwt.getAudience() != null && (jwt.getAudience().contains(SecurityProperties.MERCHANT_AUDIENCE)
                        || jwt.getAudience().contains(SecurityProperties.INTERNAL_AUDIENCE))
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "audience not accepted", null))));
        return decoder;
    }

    // Authorities: ROLE_<realm role>, SCOPE_<scope>, AUD_<audience>
    static Collection<GrantedAuthority> authorities(Jwt jwt) {
        List<GrantedAuthority> out = new ArrayList<>();
        List<String> roles = jwt.getClaimAsStringList("roles");
        if (roles != null) {
            roles.forEach(r -> out.add(new SimpleGrantedAuthority("ROLE_" + r)));
        }
        String scope = jwt.getClaimAsString("scope");
        if (scope != null) {
            for (String s : scope.split(" ")) {
                if (!s.isBlank()) {
                    out.add(new SimpleGrantedAuthority("SCOPE_" + s));
                }
            }
        }
        if (jwt.getAudience() != null) {
            jwt.getAudience().forEach(a -> out.add(new SimpleGrantedAuthority("AUD_" + a)));
        }
        return out;
    }

    @Bean
    SecurityFilterChain api(HttpSecurity http, JsonMapper json) throws Exception {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(SecurityConfig::authorities);
        converter.setPrincipalClaimName("azp");
        var operator = AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.<RequestAuthorizationContext>hasRole("operator"),
                AuthorityAuthorizationManager.<RequestAuthorizationContext>hasAuthority("AUD_" + SecurityProperties.INTERNAL_AUDIENCE));
        var merchant = AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.<RequestAuthorizationContext>hasAuthority("SCOPE_payments:read"),
                AuthorityAuthorizationManager.<RequestAuthorizationContext>hasAuthority("AUD_" + SecurityProperties.MERCHANT_AUDIENCE));
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/internal/**").access(operator)
                        .requestMatchers(HttpMethod.GET, "/v1/merchants/me").access(merchant)
                        .anyRequest().denyAll())
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.jwtAuthenticationConverter(converter))
                        .authenticationEntryPoint((req, res, e) -> write(res, json, ErrorCode.UNAUTHORIZED, 401))
                        .accessDeniedHandler((req, res, e) -> write(res, json, ErrorCode.FORBIDDEN, 403)))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> write(res, json, ErrorCode.UNAUTHORIZED, 401))
                        .accessDeniedHandler((req, res, ex) -> write(res, json, ErrorCode.FORBIDDEN, 403)));
        return http.build();
    }

    private static void write(jakarta.servlet.http.HttpServletResponse res, JsonMapper json, ErrorCode code, int status)
            throws java.io.IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (status == 401) {
            res.setHeader("WWW-Authenticate", "Bearer");
        }
        json.writeValue(res.getOutputStream(), ErrorResponse.of(code, CorrelationIdFilter.current()));
    }
}
