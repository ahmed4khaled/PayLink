package com.paylink.paylink.accounts.application;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class AccountsTimeConfiguration {
    @Bean
    Clock accountsClock() {
        return Clock.systemUTC();
    }
}
