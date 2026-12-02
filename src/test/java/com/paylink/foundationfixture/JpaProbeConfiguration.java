package com.paylink.foundationfixture;

import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@TestConfiguration(proxyBeanMethods = false)
@EntityScan(basePackageClasses = JpaProbe.class)
@EnableJpaRepositories(basePackageClasses = JpaProbeRepository.class)
class JpaProbeConfiguration {
}
