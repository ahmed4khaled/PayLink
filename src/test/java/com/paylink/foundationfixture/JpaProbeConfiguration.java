package com.paylink.foundationfixture;

import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootConfiguration(proxyBeanMethods = false)
@EnableAutoConfiguration
@EntityScan(basePackageClasses = JpaProbe.class)
@EnableJpaRepositories(basePackageClasses = JpaProbeRepository.class)
class JpaProbeConfiguration {
}
