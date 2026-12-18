package com.paylink.paylink.fraud.domain;

import com.paylink.paylink.fraud.configuration.FraudProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(FraudProperties.class)
class FraudConfiguration {
    @Bean
    FraudPolicy fraudPolicy(FraudProperties properties) {
        return new FraudPolicy(properties.maximumQualifyingAttempts(), properties.velocityBlockDuration());
    }
}
