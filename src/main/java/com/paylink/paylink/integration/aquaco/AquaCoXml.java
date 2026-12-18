package com.paylink.paylink.integration.aquaco;

import static com.paylink.paylink.integration.mock.MockEvidence.require;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.XMLStreamWriter;

import com.paylink.paylink.integration.api.BillerAdapter.BillInquiry;
import com.paylink.paylink.integration.api.BillerAdapter.BillerRequest;
import com.paylink.paylink.integration.mock.MockEvidence;
import com.paylink.paylink.shared.ContractValues;
import com.paylink.paylink.shared.Money;

/** PROPOSED PayLink AquaCo mock XML. Fixed sequence, no schema or envelope discovery. */
final class AquaCoXml {
    static final String NAMESPACE = "urn:paylink:mock:aquaco:v1";

    private AquaCoXml() {}

    static String inquiryRequest(BillInquiry inquiry) {
        return writeRequest("InquiryRequest", inquiry.providerServiceCode(), inquiry.subscriberFields(),
                inquiry.traceId().value().toString(), null, null);
    }

    static String paymentRequest(BillerRequest request) {
        return writeRequest("PaymentRequest", request.providerServiceCode(), request.subscriberFields(),
                request.correlation().value(), request.principal(), request.quotedEvidence().reference());
    }

    private static String writeRequest(String root, String serviceCode, Map<String, String> fields,
            String correlation, Money principal, String quoteReference) {
        try {
            var output = new StringWriter();
            var writer = XMLOutputFactory.newFactory().createXMLStreamWriter(output);
            writer.writeStartDocument("UTF-8", "1.0");
            start(writer, root);
            writer.writeNamespace("a", NAMESPACE);
            element(writer, "ServiceCode", serviceCode);
            element(writer, "Correlation", correlation);
            writeFields(writer, fields);
            if (principal != null) {
                money(writer, "Principal", principal);
                element(writer, "QuotedEvidenceReference", quoteReference);
            }
            writer.writeEndElement();
            writer.writeEndDocument();
            writer.close();
            return output.toString();
        } catch (XMLStreamException exception) {
            throw new IllegalStateException("Unable to encode AquaCo XML request", exception);
        }
    }

    private static void start(XMLStreamWriter writer, String localName) throws XMLStreamException {
        writer.writeStartElement("a", localName, NAMESPACE);
    }

    private static void element(XMLStreamWriter writer, String localName, String value) throws XMLStreamException {
        start(writer, localName);
        writer.writeCharacters(value);
        writer.writeEndElement();
    }

    private static void money(XMLStreamWriter writer, String localName, Money value) throws XMLStreamException {
        start(writer, localName);
        writer.writeAttribute("currency", value.currency().getCurrencyCode());
        writer.writeCharacters(value.amount().toPlainString());
        writer.writeEndElement();
    }

    private static void writeFields(XMLStreamWriter writer, Map<String, String> fields) throws XMLStreamException {
        start(writer, "SubscriberFields");
        for (var entry : new TreeMap<>(fields).entrySet()) {
            start(writer, "Field");
            writer.writeAttribute("name", entry.getKey());
            writer.writeCharacters(entry.getValue());
            writer.writeEndElement();
        }
        writer.writeEndElement();
    }

    record Response(String status, String reason, String correlation, String service, Map<String, String> fields,
            String amount, String quote, String reference, String evidence) {}

    static Response parse(String xml, String root) {
        try {
            var factory = XMLInputFactory.newDefaultFactory();
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setXMLResolver((publicId, systemId, base, namespace) -> {
                throw new XMLStreamException("External resolution disabled");
            });
            var reader = factory.createXMLStreamReader(new StringReader(xml));
            try {
                return response(reader, root);
            } finally {
                reader.close();
            }
        } catch (XMLStreamException invalid) {
            throw new IllegalArgumentException("Invalid AquaCo XML");
        }
    }

    private static Response response(XMLStreamReader reader, String root) throws XMLStreamException {
        start(reader, root, 0);
        String status = token(reader, "Status");
        String reason = token(reader, "ReasonCode");
        String correlation = token(reader, "Correlation");
        String service = token(reader, "ServiceCode");
        start(reader, "SubscriberFields", 0);
        var fields = new HashMap<String, String>();
        while (reader.nextTag() == XMLStreamConstants.START_ELEMENT) {
            reader.require(XMLStreamConstants.START_ELEMENT, NAMESPACE, "Field");
            String name = attribute(reader, "name");
            require(fields.size() < 16 && fields.putIfAbsent(name, reader.getElementText()) == null);
        }
        reader.require(XMLStreamConstants.END_ELEMENT, NAMESPACE, "SubscriberFields");
        String amount = "";
        if (!"REFUSED".equals(status)) {
            start(reader, "Principal", 1);
            String currency = attribute(reader, "currency");
            amount = reader.getElementText();
            MockEvidence.money(amount, currency);
        }
        boolean payment = !"InquiryResponse".equals(root);
        String quote = payment ? token(reader, "QuotedEvidenceReference") : "";
        String reference = payment ? token(reader, "ProviderReference") : "";
        String evidence = token(reader, "EvidenceReference");
        require(reader.nextTag() == XMLStreamConstants.END_ELEMENT);
        reader.require(XMLStreamConstants.END_ELEMENT, NAMESPACE, root);
        require(reader.next() == XMLStreamConstants.END_DOCUMENT);
        return new Response(status, reason, correlation, service, ContractValues.subscriberFields(fields),
                amount, quote, reference, evidence);
    }

    private static String attribute(XMLStreamReader reader, String name) {
        require(reader.getAttributeCount() == 1 && reader.getAttributeNamespace(0) == null
                && name.equals(reader.getAttributeLocalName(0)));
        return reader.getAttributeValue(0);
    }

    private static void start(XMLStreamReader reader, String name, int attributes) throws XMLStreamException {
        require(reader.nextTag() == XMLStreamConstants.START_ELEMENT);
        reader.require(XMLStreamConstants.START_ELEMENT, NAMESPACE, name);
        require(reader.getAttributeCount() == attributes);
    }

    private static String token(XMLStreamReader reader, String name) throws XMLStreamException {
        start(reader, name, 0);
        String value = reader.getElementText();
        ContractValues.token(value, 128);
        return value;
    }
}
