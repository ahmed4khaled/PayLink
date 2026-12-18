package com.paylink.paylink.integration.electroco;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import com.paylink.paylink.integration.api.BillerAdapter.BillInquiry;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.api.BillerAdapter.InquiryKind;
import com.paylink.paylink.integration.api.BillerAdapter.ProviderCorrelation;
import com.paylink.paylink.integration.api.BillerAdapter.ResultKind;
import com.paylink.paylink.shared.ContractIds.CorrelationId;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.ObjectMapper;

@Testcontainers
class ElectroCoV2IT {
    private static final String KEY = UUID.randomUUID().toString();
    @Container
    private static final GenericContainer<?> MOCK = new GenericContainer<>("python:3.13-slim")
            .withCopyFileToContainer(MountableFile.forHostPath("mocks/electroco-v1/server.py"), "/app/server.py")
            .withEnv("ELECTROCO_V2_MOCK_SIGNING_SECRET", KEY)
            .withCommand("python", "/app/server.py").withExposedPorts(8081).waitingFor(Wait.forHttp("/health"));

    @Test
    void signsInquirySubmissionAndStatusWithExactPiastres() {
        var mapper = new ObjectMapper();
        var timeout = Duration.ofSeconds(5);
        var uri = URI.create("http://" + MOCK.getHost() + ":" + MOCK.getFirstMappedPort());
        var adapter = new ElectroCoV2Adapter(uri, timeout, timeout, timeout, KEY, mapper);
        var fields = Map.of("meterNumber", "0012345678");
        var query = new BillInquiry("electricity", fields, new CorrelationId(UUID.randomUUID()));
        var invalid = new ElectroCoV2Adapter(uri, timeout, timeout, timeout, UUID.randomUUID().toString(), mapper);
        assertEquals(InquiryKind.UNAVAILABLE, invalid.inquire(query).kind());
        var quote = adapter.inquire(query);
        assertEquals(InquiryKind.QUOTED, quote.kind());
        var request = new BillerRequest(new ProviderCorrelation("v2-pay"), "electricity", fields,
                quote.principal().orElseThrow(), quote.evidence().orElseThrow());
        var paid = adapter.submit(request);
        assertEquals(ResultKind.CONFIRMED, paid.kind());
        assertEquals(ResultKind.UNCERTAIN, invalid.inquireStatus(request.correlation()).kind());
        assertEquals(paid, adapter.inquireStatus(request.correlation()));
    }
}
