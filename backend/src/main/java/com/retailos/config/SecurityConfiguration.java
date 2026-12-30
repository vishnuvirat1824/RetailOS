package com.retailos.config;

import java.util.List;
import jakarta.servlet.DispatcherType;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties(CorsProperties.class)
public class SecurityConfiguration {

    private static final String[] PUBLIC_ENDPOINTS = {
        "/api/v1/health",
        "/actuator/health",
        "/actuator/info",
        "/v3/api-docs/**",
        "/swagger-ui.html",
        "/swagger-ui/**"
    };

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, com.retailos.auth.AuthSettings settings) throws Exception {
        var csrfTokens = new CookieCsrfTokenRepository();
        csrfTokens.setCookieCustomizer(cookie -> cookie.sameSite("Strict").secure(settings.secureCookie()));
        var authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        var paths = PathPatternRequestMatcher.withDefaults();
        var cookieActions = new OrRequestMatcher(
            paths.matcher(HttpMethod.POST, "/api/v1/auth/login"),
            paths.matcher(HttpMethod.POST, "/api/v1/auth/refresh"),
            paths.matcher(HttpMethod.POST, "/api/v1/auth/logout"));
        var noticeStream = paths.matcher(HttpMethod.GET, "/api/v1/notifications/stream");
        return http
            .cors(Customizer.withDefaults())
            .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens)
                .requireCsrfProtectionMatcher(cookieActions))
            .logout(logout -> logout.disable())
            .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.jwtAuthenticationConverter(converter)))
            .formLogin(form -> form.disable())
            .httpBasic(basic -> basic.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(authorize -> authorize
                .requestMatchers(request -> request.getDispatcherType() == DispatcherType.ASYNC
                    && noticeStream.matches(request)).permitAll()
                .requestMatchers(PUBLIC_ENDPOINTS).permitAll()
                .requestMatchers(HttpMethod.GET, "/", "/assets/**",
                    "/webjars/bootstrap/5.3.8/css/bootstrap.min.css",
                    "/webjars/chart.js/4.5.1/dist/chart.umd.js",
                    "/index.html",
                    "/login.html",
                    "/dashboard.html",
                    "/products.html",
                    "/categories.html",
                    "/inventory.html",
                    "/suppliers.html",
                    "/purchases.html",
                    "/customers.html",
                    "/pos.html",
                    "/orders.html",
                    "/payments.html",
                    "/invoices.html",
                    "/analytics.html",
                    "/notifications.html",
                    "/ai-assistant.html",
                    "/users.html",
                    "/settings.html").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                .requestMatchers(cookieActions).permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/register").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/v1/workspace/store").authenticated()
                .requestMatchers("/api/v1/workspace/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/v1/auth/me").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/products/**", "/api/v1/categories/**")
                    .hasAnyRole("ADMIN", "MANAGER", "STAFF")
                .requestMatchers("/api/v1/products/**", "/api/v1/categories/**")
                    .hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.GET, "/api/v1/inventory/low-stock").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.GET, "/api/v1/inventory", "/api/v1/inventory/{productId}")
                    .hasAnyRole("ADMIN", "MANAGER", "STAFF")
                .requestMatchers("/api/v1/inventory/**").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers("/api/v1/suppliers/**", "/api/v1/purchases/**").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.GET, "/api/v1/customers/{id}/purchase-history/**")
                    .hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.GET, "/api/v1/customers", "/api/v1/customers/{id}")
                    .hasAnyRole("ADMIN", "MANAGER", "STAFF")
                .requestMatchers(HttpMethod.POST, "/api/v1/customers").hasAnyRole("ADMIN", "MANAGER", "STAFF")
                .requestMatchers(HttpMethod.POST, "/api/v1/pos/checkout").hasAnyRole("ADMIN", "MANAGER", "STAFF")
                .requestMatchers(HttpMethod.GET, "/api/v1/orders", "/api/v1/orders/{id}")
                    .hasAnyRole("ADMIN", "MANAGER", "STAFF")
                .requestMatchers(HttpMethod.POST, "/api/v1/orders/{id}/cancel").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.GET, "/api/v1/orders/{id}/invoice").hasAnyRole("ADMIN", "MANAGER", "STAFF")
                .requestMatchers(HttpMethod.POST, "/api/v1/orders/{id}/invoice").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers("/api/v1/payments/**").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.GET, "/api/v1/analytics/**").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.POST, "/api/v1/ai/insights").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.GET, "/api/v1/notifications", "/api/v1/notifications/stream")
                    .hasAnyRole("ADMIN", "MANAGER", "STAFF")
                .requestMatchers(HttpMethod.PUT, "/api/v1/notifications/{id}/read")
                    .hasAnyRole("ADMIN", "MANAGER", "STAFF")
                .anyRequest().denyAll())
            .build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(CorsProperties properties) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(properties.allowedOrigins());
        configuration.setAllowedMethods(List.of(
            HttpMethod.GET.name(),
            HttpMethod.POST.name(),
            HttpMethod.PUT.name(),
            HttpMethod.PATCH.name(),
            HttpMethod.DELETE.name(),
            HttpMethod.OPTIONS.name()));
        configuration.setAllowedHeaders(List.of(
            HttpHeaders.AUTHORIZATION,
            HttpHeaders.CONTENT_TYPE,
            HttpHeaders.ACCEPT,
            "Idempotency-Key",
            "Last-Event-ID",
            "X-XSRF-TOKEN",
            "X-Requested-With"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }
}

