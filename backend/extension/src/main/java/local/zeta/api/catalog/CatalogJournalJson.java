package local.zeta.api.catalog;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import local.zeta.api.common.CatalogAddresses;
import local.zeta.catalog.address.StubAddress;

import java.util.List;
import java.util.Map;

/** Selects public fields and preserves the journal's masking policy. */
final class CatalogJournalJson {
    private CatalogJournalJson() {}

    static ObjectNode page(Map<String, Object> page) {
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        ArrayNode requests = result.putArray("requests");
        for (Object event : (List<?>) page.get("requests")) {
            requests.add(summary((Map<?, ?>) event));
        }
        result.put("limit", (Integer) page.get("limit"));
        result.put("offset", (Integer) page.get("offset"));
        result.put("total", (Integer) page.get("total"));
        result.put("hasMore", (Boolean) page.get("hasMore"));
        return result;
    }

    private static ObjectNode summary(Map<?, ?> event) {
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        result.put("id", (String) event.get("id"));
        result.put("timestamp", (String) event.get("timestamp"));
        result.put("method", (String) event.get("method"));
        result.put("url", (String) event.get("url"));
        result.put("status", (Integer) event.get("status"));
        result.put("matched", (Boolean) event.get("matched"));
        StubAddress source = (StubAddress) event.get("source");
        if (source == null) result.putNull("source");
        else result.set("source", CatalogAddresses.json(source));
        return result;
    }

    static ObjectNode detail(Map<String, Object> event) {
        ObjectNode result = summary(event);
        result.put("sourceAvailable", (Boolean) event.get("sourceAvailable"));
        Map<?, ?> request = (Map<?, ?>) event.get("request");
        ObjectNode input = result.putObject("request");
        input.put("timestamp", (String) request.get("timestamp"));
        input.put("method", (String) request.get("method"));
        input.put("url", (String) request.get("url"));
        writeContent(input, request);

        Map<?, ?> response = (Map<?, ?>) event.get("response");
        ObjectNode output = result.putObject("response");
        if (response.get("status") != null) output.put("status", (Integer) response.get("status"));
        writeContent(output, response);
        if (response.get("fault") != null) output.put("fault", (String) response.get("fault"));

        Map<?, ?> mapping = (Map<?, ?>) event.get("mapping");
        if (mapping == null) result.putNull("mapping");
        else result.putObject("mapping").put("id", (String) mapping.get("id"));
        return result;
    }

    private static void writeContent(ObjectNode target, Map<?, ?> data) {
        Map<?, ?> headers = (Map<?, ?>) data.get("headers");
        if (headers != null) {
            ObjectNode fields = target.putObject("headers");
            headers.forEach((name, values) -> {
                ArrayNode array = fields.putArray((String) name);
                for (Object value : (List<?>) values) array.add((String) value);
            });
        }
        if (data.get("body") != null) target.put("body", (String) data.get("body"));
    }
}
