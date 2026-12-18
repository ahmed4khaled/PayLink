package com.paylink.paylink.payments.domain;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class PaymentAdmissionConfiguration {
    @Bean
    PersistentPaymentAdmission persistentPaymentAdmission(PaymentRepository payments,
            PaymentQuoteRepository quotes, PaymentStatusHistoryRepository history,
            com.paylink.paylink.accounts.api.AccountPort accounts, java.time.Clock clock) {
        return new PersistentPaymentAdmission(payments, quotes, history, accounts, clock);
    }

    @Bean
    DailyExposureService dailyExposureService(PaymentRepository payments) {
        return new DailyExposureService(payments);
    }
}
