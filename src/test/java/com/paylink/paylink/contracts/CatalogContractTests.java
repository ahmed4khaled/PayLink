package com.paylink.paylink.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.paylink.paylink.catalog.api.CatalogPort.ServiceDefinition;
import com.paylink.paylink.catalog.api.CatalogPort.ServiceId;
import com.paylink.paylink.catalog.api.CatalogPort.SubscriberField;
import org.junit.jupiter.api.Test;

class CatalogContractTests {
    private static final ServiceId SERVICE = new ServiceId(new UUID(0, 1));
    private static final SubscriberField METER = new SubscriberField("meterNumber", true, 64);

    @Test
    void snapshotsTheSubscriberSchema() {
        var fields = new ArrayList<>(List.of(METER));
        var service = new ServiceDefinition(SERVICE, "ElectroCo", "electricity", true, fields);

        fields.clear();
        assertEquals(List.of(METER), service.subscriberFields());
        assertThrows(UnsupportedOperationException.class, () -> service.subscriberFields().clear());
    }

    @Test
    void rejectsDuplicateNamesAndInvalidLength() {
        assertThrows(IllegalArgumentException.class, () -> new ServiceDefinition(SERVICE,
                "ElectroCo", "electricity", true, List.of(METER, new SubscriberField("meterNumber", false, 12))));
        assertThrows(IllegalArgumentException.class, () -> new SubscriberField("meterNumber", true, 0));
        assertThrows(IllegalArgumentException.class, () -> new SubscriberField("meterNumber", true, 129));
    }
}
