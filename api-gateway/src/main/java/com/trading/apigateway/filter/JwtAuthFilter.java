package com.trading.apigateway.filter;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import javax.crypto.SecretKey;

@Component
@Slf4j
public class JwtAuthFilter extends AbstractGatewayFilterFactory<JwtAuthFilter.Config> {

    @Value("${jwt.secret}")
    private String secret;

    public JwtAuthFilter() {
        super(Config.class);
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> {

            // Never trust an X-User-Id sent by the client
            ServerHttpRequest request = exchange.getRequest().mutate()
                    .headers(headers -> headers.remove("X-User-Id"))
                    .build();
            String path = request.getPath().value();

            if (isPublicEndpoint(path)) {
                return chain.filter(exchange.mutate().request(request).build());
            }

            String authHeader = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            if (authHeader == null || !authHeader.startsWith("Bearer ")) {
                return unauthorized(exchange, "Missing or invalid Authorization header");
            }

            String userId;
            try {
                Claims claims = extractClaims(authHeader.substring(7));

                if ("refresh".equalsIgnoreCase(claims.get("type", String.class))) {
                    return unauthorized(exchange, "Refresh token cannot be used here");
                }
                userId = claims.get("userId", String.class);
                if (userId == null) {
                    return unauthorized(exchange, "Token has no userId");
                }
            } catch (Exception e) {
                return unauthorized(exchange, "Invalid or expired token: " + e.getMessage());
            }

            ServerHttpRequest modified = request.mutate()
                    .header("X-User-Id", userId)
                    .build();

            return chain.filter(exchange.mutate().request(modified).build());
        };
    }

    private Claims extractClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSignInKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    // Must build the key the same way user-service does
    private SecretKey getSignInKey() {
        return Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret));
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange, String message) {
        log.warn("Unauthorized: {}", message);
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        return exchange.getResponse().setComplete();
    }

    private boolean isPublicEndpoint(String path) {
        return path.equals("/api/v1/users/register")
                || path.equals("/api/v1/users/login")
                || path.startsWith("/ws");
    }

    public static class Config {
    }
}