package com.paylink.paylink.payments.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import com.paylink.paylink.integration.api.BillerAdapter;
import org.junit.jupiter.api.Test;

class BillerAdapterRouterTests {

    @Test
    void routesToMatchingRegisteredBillerAdapter() {
        var electro = adapter("ElectroCo");
        var aqua = adapter("AquaCo");
        var router = new BillerAdapterRouter(List.of(electro, aqua));

        assertEquals(electro, router.find("ElectroCo").orElseThrow());
        assertEquals(aqua, router.find("AquaCo").orElseThrow());
        assertTrue(router.find("TopUpNet").isEmpty());
    }

    @Test
    void rejectsDuplicateAdapterCodesRatherThanChoosingArbitrarily() {
        var first = adapter("ElectroCo");
        var second = adapter("ElectroCo");

        var failure = assertThrows(IllegalStateException.class,
                () -> new BillerAdapterRouter(List.of(first, second)));

        assertEquals("Duplicate BillerAdapter registered for code: ElectroCo", failure.getMessage());
    }

    @Test
    void rejectsInvalidAdapterCode() {
        var invalid = adapter(" ");

        assertThrows(IllegalArgumentException.class, () -> new BillerAdapterRouter(List.of(invalid)));
    }

    private static BillerAdapter adapter(String code) {
        var adapter = mock(BillerAdapter.class);
        when(adapter.code()).thenReturn(code);
        return adapter;
    }
}
