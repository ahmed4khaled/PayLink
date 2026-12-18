package com.paylink.paylink.catalog.web;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogDiscoveryPort;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.BillerSummary;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.ServiceDetails;
import com.paylink.paylink.catalog.api.CatalogDiscoveryPort.ServiceSummary;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class CatalogCustomerControllerTests {
    private static final UUID BILLER_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID SERVICE_ID = UUID.fromString("20000000-0000-0000-0000-000000000002");

    @Mock
    private CatalogDiscoveryPort discovery;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new CatalogCustomerController(discovery)).build();
    }

    @Test
    void listsBillerDiscoveryUsingCustomerSafeDtos() throws Exception {
        when(discovery.listActiveBillers()).thenReturn(List.of(new BillerSummary(BILLER_ID, "electric", "Electricity")));

        mvc.perform(get("/api/v1/catalog/billers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].billerId").value(BILLER_ID.toString()))
                .andExpect(jsonPath("$[0].displayName").value("Electricity"));
    }

    @Test
    void returnsInputRulesAndDoesNotExposeProviderRoutingDetails() throws Exception {
        when(discovery.getService(new com.paylink.paylink.catalog.api.CatalogPort.ServiceId(SERVICE_ID)))
                .thenReturn(new ServiceDetails(SERVICE_ID, BILLER_ID, "electric", "Electricity", "Residential",
                        Optional.empty(), Optional.empty(), List.of(new SubscriberField("account", true, 32))));

        mvc.perform(get("/api/v1/catalog/services/{serviceId}", SERVICE_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subscriberFields[0].name").value("account"))
                .andExpect(jsonPath("$.subscriberFields[0].required").value(true))
                .andExpect(jsonPath("$.providerServiceCode").doesNotExist());
    }

    @Test
    void returnsEmptySubscriberFieldsForActiveServiceWithoutInputSchema() throws Exception {
        when(discovery.getService(new com.paylink.paylink.catalog.api.CatalogPort.ServiceId(SERVICE_ID)))
                .thenReturn(new ServiceDetails(SERVICE_ID, BILLER_ID, "electric", "Electricity", "Fixed Route",
                        Optional.empty(), Optional.empty(), List.of()));

        mvc.perform(get("/api/v1/catalog/services/{serviceId}", SERVICE_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subscriberFields").isArray())
                .andExpect(jsonPath("$.subscriberFields").isEmpty());
    }

    @Test
    void returnsAmountConstraintsAsDecimalStrings() throws Exception {
        when(discovery.listActiveServices(BILLER_ID)).thenReturn(List.of(new ServiceSummary(SERVICE_ID, BILLER_ID,
                "Residential", Optional.of(new java.math.BigDecimal("5.00")),
                Optional.of(new java.math.BigDecimal("10000.00")))));

        mvc.perform(get("/api/v1/catalog/billers/{billerId}/services", BILLER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].minimumAmount").value("5.00"))
                .andExpect(jsonPath("$[0].maximumAmount").value("10000.00"));
    }

    @Test
    void mapsMissingCatalogItemsToNotFound() throws Exception {
        when(discovery.getService(new com.paylink.paylink.catalog.api.CatalogPort.ServiceId(SERVICE_ID)))
                .thenThrow(new java.util.NoSuchElementException("Unknown service"));

        mvc.perform(get("/api/v1/catalog/services/{serviceId}", SERVICE_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Catalog item not found"));
    }

    @Test
    void rejectsNilIdentifiers() throws Exception {
        mvc.perform(get("/api/v1/catalog/services/{serviceId}", "00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CATALOG_IDENTIFIER"));
    }
}
