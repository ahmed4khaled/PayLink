package com.paylink.paylink.web;

import java.io.InputStream;

import io.swagger.v3.core.util.Yaml31;
import io.swagger.v3.oas.models.OpenAPI;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;

@Configuration
public class ApiDocumentation {
    @Bean
    OpenApiCustomizer publishedContract(Environment environment) throws java.io.IOException {
        final OpenAPI contract;
        try (InputStream stream = new ClassPathResource("openapi.yaml").getInputStream()) {
            contract = Yaml31.mapper().readValue(stream, OpenAPI.class);
        }
        if (!environment.matchesProfiles("provider-mocks & !prod & !production")) {
            contract.getPaths().remove("/api/v1/callbacks/topupnet");
        }
        if (!environment.getProperty("paylink.accounts.verification.admin-approval-enabled", Boolean.class, false)) {
            contract.getPaths().remove("/api/v1/admin/accounts/{id}/verification");
        }
        return generated -> {
            generated.setInfo(contract.getInfo());
            generated.setPaths(contract.getPaths());
            generated.setComponents(contract.getComponents());
            generated.setTags(contract.getTags());
        };
    }
}
