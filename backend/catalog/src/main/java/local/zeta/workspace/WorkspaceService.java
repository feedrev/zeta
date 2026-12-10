package local.zeta.workspace;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class WorkspaceService {
    private final WorkspaceFileWriter fileWriter;
    private final ResponseWorkspace responseWorkspace;
    private final ScenarioWorkspace scenarioWorkspace;
    private final int maxScenarioMappings;
    private final long maxScenarioMappingBytes;

    public WorkspaceService(Path scenariosRoot, Path responsesRoot, int maxFileBytes) {
        this(scenariosRoot, responsesRoot, maxFileBytes, 100, 20971520L);
    }

    public WorkspaceService(Path scenariosRoot, Path responsesRoot, int maxFileBytes,
                            int maxScenarioMappings, long maxScenarioMappingBytes) {
        if (maxFileBytes < 1 || maxFileBytes == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("File size limit must be between 1 and 2147483646 bytes");
        }

        if (maxScenarioMappings < 1) {
            throw new IllegalArgumentException("ZETA_MAX_SCENARIO_MAPPINGS must be between 1 and 2147483647");
        }
        if (maxScenarioMappingBytes < 1) {
            throw new IllegalArgumentException("ZETA_MAX_SCENARIO_MAPPING_BYTES must be between 1 and 9223372036854775807 bytes");
        }
        this.maxScenarioMappings = maxScenarioMappings;
        this.maxScenarioMappingBytes = maxScenarioMappingBytes;
        this.fileWriter = new WorkspaceFileWriter(maxFileBytes);
        this.responseWorkspace = new ResponseWorkspace(responsesRoot, fileWriter, maxFileBytes);
        this.scenarioWorkspace = new ScenarioWorkspace(scenariosRoot, fileWriter, maxFileBytes);
    }

    public static WorkspaceService fromEnvironment(Map<String, String> environment) {
        return WorkspaceEnvironment.fromEnvironment(environment);
    }

    public synchronized List<FileTreeEntry> readScenarioTree() {
        return scenarioWorkspace.readScenarioTree();
    }

    public synchronized String readScenarioFile(String relativePath) {
        return scenarioWorkspace.readScenarioFile(relativePath);
    }

    public synchronized void validateScenario(String scenarioPath) {
        scenarioWorkspace.validateScenario(scenarioPath);
    }

    public synchronized List<String> listScenarioMappingPaths(String scenarioPath) {
        return scenarioWorkspace.listMappingPaths(scenarioPath, maxScenarioMappings);
    }

    public synchronized String readMappingFile(String relativePath) {
        return scenarioWorkspace.readMappingFile(relativePath);
    }

    public ScenarioMappingBudget newScenarioMappingBudget() {
        return new ScenarioMappingBudget(maxScenarioMappingBytes);
    }

    public synchronized String readMappingFile(String relativePath, ScenarioMappingBudget budget) {
        return scenarioWorkspace.readMappingFile(relativePath, budget);
    }

    public synchronized List<String> listScenarios() {
        return scenarioWorkspace.listScenarios();
    }

    /**
     * Resolves an existing file; returns its scenario only for .json below that scenario's mappings/.
     */
    public synchronized String findMappingScenario(String relativePath) {
        try {
            return scenarioWorkspace.findMappingScenario(relativePath);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    /**
     * Reuses the writer's text/byte checks before parsing mappings or touching runtime.
     */
    public void validateContent(String content) {
        fileWriter.validateContent(content);
    }

    public synchronized List<FileTreeEntry> readResponseTree() {
        return responseWorkspace.readResponseTree();
    }

    public synchronized String readResponseFile(String relativePath) {
        return responseWorkspace.readResponseFile(relativePath);
    }

    public synchronized void writeResponseFile(String relativePath, String content) {
        try {
            responseWorkspace.writeResponseFile(relativePath, content);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        } catch (UnsupportedOperationException failure) {
            throw new WorkspaceException(WorkspaceErrorCode.IO_ERROR, "Safe atomic replacement is not supported", failure);
        }
    }

    /**
     * Expected access/type errors must precede a coordinated file/runtime mutation. The writer rechecks.
     */
    public synchronized void validateScenarioFileWrite(String relativePath) {
        try {
            scenarioWorkspace.validateScenarioFileWrite(relativePath);
        } catch (IOException error) {
            throw WorkspaceException.fromIOException(error);
        }
    }

    public synchronized void writeScenarioFile(String relativePath, String content) {
        try {
            scenarioWorkspace.writeScenarioFile(relativePath, content);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        } catch (UnsupportedOperationException failure) {
            throw new WorkspaceException(WorkspaceErrorCode.IO_ERROR, "Safe atomic replacement is not supported", failure);
        }
    }

    /**
     * Renames a response object within its parent; external path replacement is outside MVP guarantees.
     */
    public synchronized String renameResponseObject(String relativePath, String newName) {
        try {
            return responseWorkspace.renameResponseObject(relativePath, newName);
        } catch (FileAlreadyExistsException conflict) {
            throw failure(WorkspaceErrorCode.ALREADY_EXISTS, "An object with this name already exists", conflict);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    public synchronized ScenarioRenamePlan planScenarioRename(String relativePath, String newName) {
        try {
            return scenarioWorkspace.planScenarioRename(relativePath, newName);
        } catch (FileAlreadyExistsException conflict) {
            throw failure(WorkspaceErrorCode.ALREADY_EXISTS, "An object with this name already exists", conflict);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    public synchronized String renameScenarioObject(String relativePath, String newName) {
        try {
            return scenarioWorkspace.renameScenarioObject(relativePath, newName);
        } catch (FileAlreadyExistsException conflict) {
            throw failure(WorkspaceErrorCode.ALREADY_EXISTS, "An object with this name already exists", conflict);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    public synchronized void deleteResponseObject(String relativePath) {
        try {
            responseWorkspace.deleteResponseObject(relativePath);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    /**
     * The coordinator holds this workspace monitor through preparation, stop and execution.
     */
    public synchronized ScenarioDeletionPlan planScenarioDeletion(String relativePath) {
        try {
            return scenarioWorkspace.planScenarioDeletion(relativePath);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    /**
     * Executes an already checked plan. Failures here can leave a partially deleted tree.
     */
    public synchronized void executeScenarioDeletion(ScenarioDeletionPlan plan) {
        try {
            scenarioWorkspace.executeScenarioDeletion(plan);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    /**
     * Atomically creates one empty object; parents must already exist.
     */
    public synchronized void createResponseObject(String relativePath, boolean directory) {
        try {
            responseWorkspace.createResponseObject(relativePath, directory);
        } catch (FileAlreadyExistsException conflict) {
            throw failure(WorkspaceErrorCode.ALREADY_EXISTS, "An object with this name already exists", conflict);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    /**
     * Complete expected creation checks before the coordinator starts mutating files.
     */
    public synchronized void validateScenarioObjectCreation(String relativePath, String type) {
        prepareScenarioCreation(relativePath, type);
    }

    /**
     * Creates a scenario-area object after validating its effect on scenario topology.
     */
    public synchronized void createScenarioObject(String relativePath, String type) {
        Path target = prepareScenarioCreation(relativePath, type);
        try {
            scenarioWorkspace.createScenarioObject(target, type);
        } catch (FileAlreadyExistsException conflict) {
            throw failure(WorkspaceErrorCode.ALREADY_EXISTS, "An object with this name already exists", conflict);
        } catch (IOException error) {
            throw WorkspaceException.fromIOException(error);
        }
    }

    private Path prepareScenarioCreation(String relativePath, String type) {
        try {
            return scenarioWorkspace.prepareScenarioCreation(relativePath, type);
        } catch (IOException error) {
            throw WorkspaceException.fromIOException(error);
        }
    }

    private static WorkspaceException failure(WorkspaceErrorCode problem, String message, Throwable cause) {
        return new WorkspaceException(problem, message, cause);
    }
}
