package local.zeta.catalog;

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

final class ScenarioBundleReader {
    private final ScenarioTree scenarios;
    private final StubWorkspace workspace;
    private final CatalogPaths paths;
    private final int maxStubs;
    private final long maxMappingBytes;
    private final long maxBodyBytes;

    ScenarioBundleReader(ScenarioTree scenarios, StubWorkspace workspace, CatalogPaths paths,
                         int maxStubs, long maxMappingBytes, long maxBodyBytes) {
        if (maxStubs < 1) throw new IllegalArgumentException("ZETA_MAX_SCENARIO_MAPPINGS must be positive");
        if (maxMappingBytes < 1) throw new IllegalArgumentException("ZETA_MAX_SCENARIO_MAPPING_BYTES must be positive");
        if (maxBodyBytes < 1) throw new IllegalArgumentException("ZETA_MAX_SCENARIO_BODY_BYTES must be positive");
        this.scenarios = scenarios;
        this.workspace = workspace;
        this.paths = paths;
        this.maxStubs = maxStubs;
        this.maxMappingBytes = maxMappingBytes;
        this.maxBodyBytes = maxBodyBytes;
    }

    ScenarioBundle read(ScenarioAddress address) throws IOException {
        List<String> stubPaths = stubPaths(address);
        ScenarioMappingBudget mappingBudget = new ScenarioMappingBudget(maxMappingBytes);
        ScenarioMappingBudget bodyBudget = ScenarioMappingBudget.forBodies(maxBodyBytes);
        List<ScenarioBundle.Stub> stubs = new ArrayList<>();
        for (String path : stubPaths) {
            StubAddress stub = new StubAddress(address, path);
            String mapping = workspace.readStoredMapping(stub, mappingBudget);
            workspace.checkBodySize(stub, bodyBudget);
            stubs.add(new ScenarioBundle.Stub(stub, mapping, CatalogPaths.bodyFileName(stub),
                    paths.wireMockKey(stub)));
        }
        return new ScenarioBundle(address, stubs);
    }

    void checkReplacementLimits(StubAddress target, long replacementBytes, boolean replacingMapping) throws IOException {
        ScenarioAddress address = target.getScenario();
        List<String> stubPaths = stubPaths(address);
        if (!stubPaths.contains(target.getPath())) {
            throw new WorkspaceException(WorkspaceErrorCode.NOT_FOUND, "The stub was not found in the scenario");
        }

        ScenarioMappingBudget mappingBudget = new ScenarioMappingBudget(maxMappingBytes);
        ScenarioMappingBudget bodyBudget = ScenarioMappingBudget.forBodies(maxBodyBytes);
        for (String path : stubPaths) {
            StubAddress stub = new StubAddress(address, path);
            boolean replacing = stub.equals(target);
            if (replacing && replacingMapping) {
                mappingBudget.consume(replacementBytes);
            } else {
                workspace.readStoredMapping(stub, mappingBudget);
            }

            if (replacing && !replacingMapping) {
                bodyBudget.consume(replacementBytes);
            } else {
                workspace.checkBodySize(stub, bodyBudget);
            }
        }
    }

    private List<String> stubPaths(ScenarioAddress address) throws IOException {
        Path scenario = scenarios.resolveScenario(address);
        checkScenarioRoot(scenario);
        StubTreeInventory inventory = new StubTreeInventory(true, maxStubs);
        inventory.readMappings(paths.mappingsRoot(address));
        inventory.checkBodyTree(paths.scenarioResponses(address));
        return inventory.stubs();
    }

    private static void checkScenarioRoot(Path scenario) throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(scenario)) {
            for (Path child : directory) {
                String name = child.getFileName().toString();
                if (name.equals(ScenarioTree.MAPPINGS) || name.startsWith(CatalogFiles.TEMPORARY_PREFIX)) continue;
                throw new WorkspaceException(WorkspaceErrorCode.DAMAGED_SCENARIO,
                        "The scenario contains an unmanaged entry outside mappings");
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }
}
