package com.paylink.paylink.integration.electroco;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import com.paylink.paylink.integration.api.BillerAdapter;
import com.paylink.paylink.shared.ContractValues;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import tools.jackson.databind.ObjectMapper;

/** Registers exactly one ElectroCo strategy for the existing ElectroCo catalog routing key. */
@Configuration
class ElectroCoAdapterSelection implements EnvironmentAware {
    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Bean
    BillerAdapter electroCoAdapter(
            @Value("${electroco.version:v1}") String version,
            @Value("${electroco.v1.base-url:http://localhost:8081}") URI v1BaseUri,
            @Value("${electroco.v1.payment-timeout:PT10S}") Duration paymentTimeout,
            @Value("${electroco.v1.inquiry-timeout:PT5S}") Duration inquiryTimeout,
            @Value("${electroco.v2.base-url:http://localhost:8081}") URI v2BaseUri,
            @Value("${electroco.v2.mock-signing-secret:}") String v2Secret,
            ObjectMapper objectMapper) {
        ContractValues.token(version, 8);
        return switch (version) {
            case "v1" -> new ElectroCoV1Adapter(v1BaseUri, paymentTimeout, inquiryTimeout,
                    statusTimeout(), objectMapper);
            case "v2" -> selectV2(v2BaseUri, paymentTimeout, inquiryTimeout, v2Secret, objectMapper);
            default -> throw new IllegalStateException("Unsupported ElectroCo version: " + version);
        };
    }

    private Duration statusTimeout() {
        return environment.getProperty("electroco.v1.status-timeout", Duration.class, Duration.ofSeconds(5));
    }

    private ElectroCoV2Adapter selectV2(URI baseUri, Duration paymentTimeout, Duration inquiryTimeout,
            String secret, ObjectMapper objectMapper) {
        List<String> profiles = List.of(environment.getActiveProfiles());
        if (!profiles.contains("electroco-mock") || profiles.contains("prod") || profiles.contains("production")
                || !"http".equals(baseUri.getScheme()) || baseUri.getHost() == null
                || !List.of("localhost", "127.0.0.1", "electroco-mock").contains(baseUri.getHost())) {
            throw new IllegalStateException("ElectroCo V2 is restricted to the electroco-mock Spring profile");
        }
        return new ElectroCoV2Adapter(baseUri, paymentTimeout, inquiryTimeout, statusTimeout(), secret, objectMapper);
    }
}
