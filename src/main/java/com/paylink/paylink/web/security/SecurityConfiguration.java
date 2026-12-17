package com.paylink.paylink.web.security;

import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.paylink.paylink.auth.api.AuthenticationUseCases;

/** Explicit stateless allowlist for the public and role-protected HTTP surface. */
@Configuration
@EnableWebSecurity
public class SecurityConfiguration {
    @Bean
    SecurityFilterChain payLinkSecurityFilterChain(HttpSecurity http, AuthenticationUseCases authentication,
            ApiProblemWriter problems, CorsConfigurationSource corsConfigurationSource) throws Exception {
        var correlationFilter = new CorrelationIdFilter(problems);
        var bearerFilter = new BearerTokenAuthenticationFilter(authentication, problems);
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) -> {
                            response.setHeader("WWW-Authenticate", "Bearer realm=\"PayLink\"");
                            problems.write(request, response, 401, "Authentication required",
                                    "A valid authenticated session is required.", "AUTHENTICATION_REQUIRED");
                        })
                        .accessDeniedHandler((request, response, failure) -> problems.write(request, response,
                                403, "Access denied", "The authenticated actor's role is not permitted.",
                                "FORBIDDEN")))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/accounts").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/logout").hasAnyRole(
                                "CUSTOMER", "AGENT", "SUPPORT", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/accounts/me").hasAnyRole(
                                "CUSTOMER", "AGENT", "SUPPORT", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/accounts/*").hasAnyRole("SUPPORT", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/accounts/*/blocks").hasRole("SUPPORT")
                        .requestMatchers(HttpMethod.POST, "/api/v1/accounts/*/blocks").hasRole("SUPPORT")
                        .requestMatchers(HttpMethod.POST, "/api/v1/accounts/*/blocks/*/lift").hasRole("SUPPORT")
                        .requestMatchers(HttpMethod.GET, "/api/v1/wallet/balance",
                                "/api/v1/wallet/movements").hasAnyRole("CUSTOMER", "AGENT")
                        .requestMatchers(HttpMethod.POST, "/api/v1/agents/cash-top-ups").hasRole("AGENT")
                        .anyRequest().denyAll());
        http.addFilterBefore(
                correlationFilter,
                org.springframework.security.web.context.SecurityContextHolderFilter.class);
        http.addFilterBefore(bearerFilter, AnonymousAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    CorsConfigurationSource payLinkCorsConfigurationSource(
            @Value("${paylink.security.cors.allowed-origins:http://localhost:3000}") String origins) {
        List<String> allowedOrigins = Arrays.stream(origins.split(","))
                .map(String::trim).filter(value -> !value.isEmpty()).toList();
        if (allowedOrigins.isEmpty() || allowedOrigins.contains("*")) {
            throw new IllegalArgumentException("CORS must name explicit allowed origins");
        }
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(allowedOrigins);
        cors.setAllowedMethods(List.of("GET", "POST", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "X-Correlation-Id",
                "Idempotency-Key"));
        cors.setExposedHeaders(List.of("X-Correlation-Id", "Location"));
        cors.setAllowCredentials(false);
        cors.setMaxAge(600L);
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }
}
