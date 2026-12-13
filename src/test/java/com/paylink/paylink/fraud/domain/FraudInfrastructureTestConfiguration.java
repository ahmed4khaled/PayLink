package com.paylink.paylink.fraud.domain;

import org.mockito.Mockito;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** Supplies Fraud persistence in application tests that intentionally scan only a partial repository set. */
@TestConfiguration(proxyBeanMethods = false)
public class FraudInfrastructureTestConfiguration {
    @Bean
    PaymentAttemptRepository paymentAttemptRepository() {
        return Mockito.mock(PaymentAttemptRepository.class);
    }
}
