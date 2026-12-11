package local.zeta.wiremock.mapping;

import com.github.tomakehurst.wiremock.common.Errors;
import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.common.JsonException;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import local.zeta.catalog.ScenarioAddress;
import local.zeta.catalog.ScenarioBundle;
import local.zeta.catalog.StubAddress;
import local.zeta.catalog.mapping.CatalogMapping;
import local.zeta.workspace.WorkspaceException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Prepares native runtime mappings without registering them or writing files. */
public final class WireMockMappingPreparer {
    public PreparedScenario prepareScenario(ScenarioBundle bundle) {
        Map<StubAddress, PreparedMapping> prepared = new LinkedHashMap<>();
        Map<UUID, String> ids = new HashMap<>();
        for (ScenarioBundle.Stub stub : bundle.getStubs()) {
            StubAddress address = stub.getAddress();
            PreparedMapping rule = prepareStub(address, stub.getMapping(), stub.getBodyFileName(), stub.getWireMockKey());
            requireUniqueId(rule, ids, address);
            prepared.put(address, rule);
        }
        return new PreparedScenario(bundle.getScenario(), prepared);
    }

    /** Prepares one managed mapping using the response key provided by Catalog. */
    public PreparedMapping prepareStub(StubAddress address, String content, String bodyFileName, String wireMockKey) {
        ScenarioAddress scenario = address.getScenario();
        String source = "project " + scenario.getProject().getKey()
                + ", scenario " + scenario.getPath() + ", stub " + address.getPath();
        String executableJson;
        try {
            executableJson = CatalogMapping.transfer(content, bodyFileName, wireMockKey, false);
        } catch (WorkspaceException failure) {
            throw new MappingException(source, address, "Invalid stored mapping: " + failure.getMessage(), failure,
                    "The stored mapping does not meet the Catalog mapping rules.");
        }
        return prepareMapping(source, executableJson, address);
    }

    public List<PreparedMapping> prepareMappings(String scenarioPath, List<String> sourcePaths,
                                                 Function<String, String> readContent) {
        List<PreparedMapping> prepared = new ArrayList<>();
        Map<UUID, String> ids = new HashMap<>();
        for (String sourcePath : sourcePaths) {
            PreparedMapping rule = prepare(scenarioPath, sourcePath, readContent.apply(sourcePath));
            requireUniqueId(rule, ids, null);
            prepared.add(rule);
        }
        return List.copyOf(prepared);
    }

    private static void requireUniqueId(PreparedMapping rule, Map<UUID, String> ids, StubAddress address) {
        UUID id = rule.getId();
        String previous = ids.putIfAbsent(id, rule.getSourcePath());
        if (previous != null) {
            throw new MappingException(rule.getSourcePath(), address, "Duplicate effective UUID " + id
                    + " (also in " + previous + ")", null, "Another mapping in the scenario uses this UUID.");
        }
    }

    /** Prepares one submitted legacy definition using exactly the same parser as full activation. */
    public PreparedMapping prepare(String scenarioPath, String sourcePath, String content) {
        return prepareMapping(sourcePath, content, null);
    }

    private PreparedMapping prepareMapping(String sourcePath, String content, StubAddress address) {
        StubMapping mapping;
        UUID declaredId;
        try {
            String json = content;
            if (json.startsWith("\uFEFF")) json = json.substring(1);
            // CatalogMapping.transfer has already checked that the input has exactly one object.
            Map<?, ?> definition = address == null ? readLegacyDefinition(json) : Json.read(json, Map.class);
            if (definition.containsKey("id") && definition.containsKey("uuid")
                    && !Objects.equals(Json.read(Json.write(definition.get("id")), UUID.class),
                            Json.read(Json.write(definition.get("uuid")), UUID.class))) {
                throw new MappingException(sourcePath, address, "Invalid WireMock mapping: Conflicting id and uuid aliases",
                        new IllegalArgumentException("Conflicting id and uuid aliases"),
                        "Mapping id and uuid must identify the same rule.");
            }
            mapping = StubMapping.buildFrom(json);
            declaredId = definition.get("id") != null || definition.get("uuid") != null ? mapping.getId() : null;
            if (mapping == null) throw new IllegalArgumentException("Expected a WireMock mapping object, not null");
            // Missing id is already generated by StubMapping. Explicit null follows the
            // same native UUID allocation as WireMockApp.addStubMapping, without calling Admin.
            if (mapping.getId() == null) mapping.setId(new StubMapping().getId());
            mapping.setPersistent(false);
        } catch (MappingException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new MappingException(sourcePath, address, "Invalid WireMock mapping: " + failure.getMessage(),
                    failure, nativeDiagnostic(failure));
        }
        return new PreparedMapping(sourcePath, mapping, declaredId);
    }

    private static String nativeDiagnostic(RuntimeException failure) {
        if (failure instanceof JsonException) {
            Errors.Error.Source source = ((JsonException) failure).getErrors().first().getSource();
            String pointer = source == null ? null : source.getPointer();
            if (pointer != null) {
                for (String field : List.of("request", "response", "id", "uuid")) {
                    if (pointer.equals("/" + field) || pointer.startsWith("/" + field + "/")) {
                        return "WireMock rejected the mapping field " + field + ". Check its value and type.";
                    }
                }
            }
        }
        return "WireMock rejected the mapping definition. Check the request and response fields and value types.";
    }

    private static Map<?, ?> readLegacyDefinition(String json) {
        // The array exposes trailing roots to WireMock's public parser.
        List<?> roots = Json.read("[\n" + json + "\n]", List.class);
        if (roots.size() != 1 || !(roots.get(0) instanceof Map)) {
            throw new IllegalArgumentException("Expected exactly one WireMock mapping object");
        }
        return (Map<?, ?>) roots.get(0);
    }
}
