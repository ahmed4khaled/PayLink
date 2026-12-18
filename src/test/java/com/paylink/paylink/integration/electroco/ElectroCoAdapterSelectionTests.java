package com.paylink.paylink.integration.electroco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.ObjectMapper;

class ElectroCoAdapterSelectionTests {
    @Test
    void selectsV1ByDefaultAndV2OnlyInExplicitMockProfile() {
        var selection = new ElectroCoAdapterSelection();
        selection.setEnvironment(new StandardEnvironment());
        var v1 = selection.electroCoAdapter("v1", URI.create("http://localhost:8081"),
                Duration.ofSeconds(10), Duration.ofSeconds(5), URI.create("http://localhost:8081"),
                "", new ObjectMapper());
        assertEquals(ElectroCoV1Adapter.class, v1.getClass());

        var mockEnvironment = new StandardEnvironment();
        mockEnvironment.setActiveProfiles("electroco-mock");
        selection.setEnvironment(mockEnvironment);
        var v2 = selection.electroCoAdapter("v2", URI.create("http://localhost:8081"),
                Duration.ofSeconds(10), Duration.ofSeconds(5), URI.create("http://localhost:8081"),
                "test-secret", new ObjectMapper());
        assertEquals(ElectroCoV2Adapter.class, v2.getClass());
        assertEquals("ElectroCo", v2.code());
    }

    @Test
    void rejectsUnsupportedAndProductionV2Selection() {
        var selection = new ElectroCoAdapterSelection();
        selection.setEnvironment(new StandardEnvironment());
        for (var profile : new String[] {"prod", "production"}) {
            var mixed = new StandardEnvironment();
            mixed.setActiveProfiles("electroco-mock", profile);
            selection.setEnvironment(mixed);
            assertThrows(IllegalStateException.class, () -> selection.electroCoAdapter("v2",
                    URI.create("http://localhost:8081"), Duration.ofSeconds(10), Duration.ofSeconds(5),
                    URI.create("http://localhost:8081"), "test-secret", new ObjectMapper()));
        }
        selection.setEnvironment(new StandardEnvironment());
        var unsupported = assertThrows(IllegalStateException.class, () -> selection.electroCoAdapter("v3",
                URI.create("http://localhost:8081"), Duration.ofSeconds(10), Duration.ofSeconds(5),
                URI.create("http://localhost:8081"), "", new ObjectMapper()));
        assertEquals("Unsupported ElectroCo version: v3", unsupported.getMessage());
        assertThrows(IllegalStateException.class, () -> selection.electroCoAdapter("v2",
                URI.create("http://localhost:8081"), Duration.ofSeconds(10), Duration.ofSeconds(5),
                URI.create("http://localhost:8081"), "test-secret", new ObjectMapper()));
    }
}
