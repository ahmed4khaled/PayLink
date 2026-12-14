package com.paylink.paylink.payments.application;

import java.time.Clock;

import com.paylink.paylink.payments.configuration.PaymentQuoteProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PaymentQuoteProperties.class)
class PaymentInquiryConfiguration {

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    Clock paymentClock() {
        return Clock.systemUTC();
    }
}
