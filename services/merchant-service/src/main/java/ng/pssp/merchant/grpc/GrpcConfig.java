package ng.pssp.merchant.grpc;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.security.oauth2.jwt.JwtDecoder;

@Configuration
public class GrpcConfig {

    @Bean
    @GlobalServerInterceptor
    GrpcAuthInterceptor grpcAuthInterceptor(JwtDecoder decoder) {
        return new GrpcAuthInterceptor(decoder);
    }
}
