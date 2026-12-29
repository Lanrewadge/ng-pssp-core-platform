package ng.pssp.merchant.grpc;

import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.util.List;
import ng.pssp.merchant.security.SecurityProperties;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

// Internal callers only: a valid token with the pssp-internal audience and the pssp-service role
public class GrpcAuthInterceptor implements ServerInterceptor {

    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    static final String REQUIRED_ROLE = "pssp-service";

    private final JwtDecoder decoder;

    public GrpcAuthInterceptor(JwtDecoder decoder) {
        this.decoder = decoder;
    }

    @Override
    public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
        if (call.getMethodDescriptor().getServiceName().equals("grpc.health.v1.Health")) {
            return next.startCall(call, headers);
        }
        String header = headers.get(AUTHORIZATION);
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return reject(call, Status.UNAUTHENTICATED.withDescription("bearer token required"));
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(header.substring(7).trim());
        } catch (JwtException e) {
            return reject(call, Status.UNAUTHENTICATED.withDescription("invalid token"));
        }
        List<String> roles = jwt.getClaimAsStringList("roles");
        if (!jwt.getAudience().contains(SecurityProperties.INTERNAL_AUDIENCE) || roles == null || !roles.contains(REQUIRED_ROLE)) {
            return reject(call, Status.PERMISSION_DENIED.withDescription("caller not allowed"));
        }
        return next.startCall(call, headers);
    }

    private static <Q, R> ServerCall.Listener<Q> reject(ServerCall<Q, R> call, Status status) {
        call.close(status, new Metadata());
        return new ServerCall.Listener<>() {
        };
    }
}
