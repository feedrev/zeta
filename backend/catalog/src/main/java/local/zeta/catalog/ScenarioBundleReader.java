package local.zeta.catalog;

import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.StubAddress;
import local.zeta.catalog.storage.StoredStubReader;
import local.zeta.catalog.storage.StubInventory;
import local.zeta.workspace.ScenarioMappingBudget;
import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.util.ArrayList;
import java.util.List;

import static local.zeta.naming.CatalogNames.MAPPINGS;
import static local.zeta.naming.CatalogNames.TEMPORARY_PREFIX;

final class ScenarioBundleReader {
    private final ScenarioTree scenarios;
    private final StoredStubReader reader;
    private final CatalogPaths paths;
    private final int maxStubs;
    private final long maxMappingBytes;
    private final long maxBodyBytes;

    ScenarioBundleReader(ScenarioTree scenarios, StoredStubReader reader, CatalogPaths paths,
                         int maxStubs, long maxMappingBytes, long maxBodyBytes) {
        if (maxStubs < 1) throw new IllegalArgumentException("ZETA_MAX_SCENARIO_MAPPINGS must be positive");
        if (maxMappingBytes < 1) throw new IllegalArgumentException("ZETA_MAX_SCENARIO_MAPPING_BYTES must be positive");
        if (maxBodyBytes < 1) throw new IllegalArgumentException("ZETA_MAX_SCENARIO_BODY_BYTES must be positive");
        this.scenarios = scenarios;
        this.reader = reader;
        this.paths = paths;
        this.maxStubs = maxStubs;
        this.maxMappingBytes = maxMappingBytes;
        this.maxBodyBytes = maxBodyBytes;
    }

    ScenarioBundle read(ScenarioAddress address) throws IOException {
        List<String> stubNames = stubNames(address);
        ScenarioMappingBudget mappingBudget = new ScenarioMappingBudget(maxMappingBytes);
        ScenarioMappingBudget bodyBudget = ScenarioMappingBudget.forBodies(maxBodyBytes);
        List<ScenarioBundle.Stub> stubs = new ArrayList<>();
        for (String name : stubNames) {
            StubAddress stub = new StubAddress(address, name);
            Path body = paths.responseFile(stub);
            String mapping = reader.readMapping(paths.mappingFile(stub), body, mappingBudget);
            reader.checkBodySize(body, bodyBudget);
            stubs.add(new ScenarioBundle.Stub(stub, mapping, CatalogPaths.bodyFileName(stub),
                    paths.wireMockKey(stub)));
        }
        return new ScenarioBundle(address, stubs);
    }

    void checkReplacementLimits(StubAddress target, long replacementBytes, boolean replacingMapping) throws IOException {
        ScenarioAddress address = target.getScenario();
        List<String> stubNames = stubNames(address);
        if (!stubNames.contains(target.getName())) {
            throw new WorkspaceException(WorkspaceErrorCode.NOT_FOUND, "The stub was not found in the scenario");
        }

        ScenarioMappingBudget mappingBudget = new ScenarioMappingBudget(maxMappingBytes);
        ScenarioMappingBudget bodyBudget = ScenarioMappingBudget.forBodies(maxBodyBytes);
        for (String name : stubNames) {
            StubAddress stub = new StubAddress(address, name);
            Path body = paths.responseFile(stub);
            boolean replacing = stub.equals(target);
            if (replacing && replacingMapping) {
                mappingBudget.consume(replacementBytes);
            } else {
                reader.readMapping(paths.mappingFile(stub), body, mappingBudget);
            }

            if (replacing && !replacingMapping) {
                bodyBudget.consume(replacementBytes);
            } else {
                reader.checkBodySize(body, bodyBudget);
            }
        }
    }

    private List<String> stubNames(ScenarioAddress address) throws IOException {
        Path scenario = scenarios.resolveScenario(address);
        checkScenarioRoot(scenario);
        StubInventory inventory = new StubInventory(true, maxStubs);
        return inventory.read(paths.mappingsRoot(address), paths.scenarioResponses(address));
    }

    private static void checkScenarioRoot(Path scenario) throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(scenario)) {
            for (Path child : directory) {
                String name = child.getFileName().toString();
                if (name.equals(MAPPINGS) || name.startsWith(TEMPORARY_PREFIX)) continue;
                throw new WorkspaceException(WorkspaceErrorCode.DAMAGED_SCENARIO,
                        "The scenario contains an unmanaged entry outside mappings");
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }
}
