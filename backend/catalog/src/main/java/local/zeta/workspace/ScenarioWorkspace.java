package local.zeta.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AccessMode;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class ScenarioWorkspace {
    private final Path scenariosRoot;
    private final WorkspaceFileWriter fileWriter;
    private final int maxFileBytes;

    public ScenarioWorkspace(Path scenariosRoot, WorkspaceFileWriter fileWriter, int maxFileBytes) {
        this.scenariosRoot = scenariosRoot;
        this.fileWriter = fileWriter;
        this.maxFileBytes = maxFileBytes;
    }

    public List<FileTreeEntry> readScenarioTree() {
        return WorkspaceReader.readTree(WorkspaceArea.scenarios(scenariosRoot));
    }

    public String readScenarioFile(String relativePath) {
        return WorkspaceReader.readFile(WorkspaceArea.scenarios(scenariosRoot), relativePath, maxFileBytes);
    }

    public void validateScenario(String scenarioPath) {
        try {
            Path scenario = scenarioDirectory(scenarioPath);
            try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(scenario)) {
                validateMappingsDirectory(directory, scenario.getFileSystem().getPath("mappings"));
            }
        } catch (IOException failure) {
            throw WorkspaceReader.ioFailure(failure);
        }
    }

    private Path scenarioDirectory(String scenarioPath) throws IOException {
        WorkspaceArea area = WorkspaceArea.scenarios(scenariosRoot);
        Path scenario = WorkspacePaths.resolve(area.getRoot(), scenarioPath, false);
        if (scenario.equals(area.getRoot()) || !ScenarioPaths.isScenarioLocation(area.getRoot(), scenario)) {
            throw WorkspaceReader.failure(WorkspaceErrorCode.INVALID_PATH, "The requested directory is not a user scenario");
        }
        return scenario;
    }

    private void validateMappingsDirectory(SecureDirectoryStream<Path> directory, Path name) throws IOException {
        BasicFileAttributes attributes;
        try {
            attributes = directory.getFileAttributeView(name, BasicFileAttributeView.class,
                    LinkOption.NOFOLLOW_LINKS).readAttributes();
        } catch (NoSuchFileException absent) {
            throw WorkspaceReader.failure(WorkspaceErrorCode.INVALID_PATH, "The requested directory has no immediate mappings directory");
        }
        if (attributes.isSymbolicLink())
            throw WorkspaceReader.failure(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
        if (!attributes.isDirectory())
            throw WorkspaceReader.failure(WorkspaceErrorCode.NOT_DIRECTORY, "The scenario mappings object is not a directory");
    }

    public List<String> listMappingPaths(String scenarioPath, int maxMappings) {
        try {
            WorkspaceArea area = WorkspaceArea.scenarios(scenariosRoot);

            Path scenario = scenarioDirectory(scenarioPath);
            String canonical = WorkspacePaths.slashPath(area.getRoot().relativize(scenario));
            try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(scenario)) {
                Path name = scenario.getFileSystem().getPath("mappings");
                validateMappingsDirectory(directory, name);
                try (SecureDirectoryStream<Path> mappings = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                    List<String> paths = new ArrayList<>();
                    readMappingPaths(mappings, canonical + "/mappings", new HashSet<>(), paths, maxMappings);
                    paths.sort(String::compareTo);
                    return List.copyOf(paths);
                }
            }
        } catch (DirectoryIteratorException failure) {
            throw WorkspaceReader.ioFailure(failure.getCause());
        } catch (IOException failure) {
            throw WorkspaceReader.ioFailure(failure);
        }
    }

    public String readMappingFile(String relativePath) {
        return readMappingFile(relativePath, null);
    }

    public String readMappingFile(String relativePath, ScenarioMappingBudget budget) {
        try {
            Path file = WorkspacePaths.resolve(WorkspaceArea.scenarios(scenariosRoot).getRoot(), relativePath, false);
            try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(file.getParent())) {
                Path name = file.getFileName();
                SecureFileAccess.requireRegularFile(directory, name);
                if (directory.getFileAttributeView(name, BasicFileAttributeView.class,
                        LinkOption.NOFOLLOW_LINKS).readAttributes().size() > maxFileBytes) {
                    throw WorkspaceReader.tooLarge();
                }
                try (InputStream input = Channels.newInputStream(directory.newByteChannel(name,
                        Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)))) {
                    return WorkspaceReader.readText(input, maxFileBytes, budget);
                }
            }
        } catch (WorkspaceException failure) {
            throw new WorkspaceException(failure.getProblem(), relativePath + ": " + failure.getMessage(), failure);
        } catch (IOException failure) {
            WorkspaceException translated = WorkspaceReader.ioFailure(failure);
            throw new WorkspaceException(translated.getProblem(), relativePath + ": " + translated.getMessage(), failure);
        }
    }

    private void readMappingPaths(SecureDirectoryStream<Path> directory, String parent,
                                  Set<Object> ancestors, List<String> paths, int maxMappings) throws IOException {
        Object key = directory.getFileAttributeView(BasicFileAttributeView.class).readAttributes().fileKey();
        if (key != null && !ancestors.add(key))
            throw WorkspaceReader.failure(WorkspaceErrorCode.FORBIDDEN_PATH, "Recursive directory cycles are not allowed");
        try {
            for (Path child : directory) {
                Path name = child.getFileName();
                String path = parent + "/" + name;
                try {
                    BasicFileAttributes attributes = directory.getFileAttributeView(name, BasicFileAttributeView.class,
                            LinkOption.NOFOLLOW_LINKS).readAttributes();
                    if (attributes.isSymbolicLink())
                        throw WorkspaceReader.failure(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
                    if (attributes.isDirectory()) {
                        try (SecureDirectoryStream<Path> nested = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                            readMappingPaths(nested, path, ancestors, paths, maxMappings);
                        }
                    } else if (!attributes.isRegularFile()) {
                        throw WorkspaceReader.failure(WorkspaceErrorCode.NOT_FILE, "Unsupported filesystem object");
                    } else if (name.toString().endsWith(".json")) {
                        if (paths.size() >= maxMappings) {
                            throw WorkspaceReader.failure(WorkspaceErrorCode.SCENARIO_LIMIT_EXCEEDED,
                                    "Scenario exceeds ZETA_MAX_SCENARIO_MAPPINGS (" + maxMappings + ")");
                        }
                        paths.add(path);
                    }
                } catch (WorkspaceException failure) {
                    throw new WorkspaceException(failure.getProblem(), path + ": " + failure.getMessage(), failure);
                } catch (IOException failure) {
                    WorkspaceException translated = WorkspaceReader.ioFailure(failure);
                    throw new WorkspaceException(translated.getProblem(), path + ": " + translated.getMessage(), failure);
                }
            }
        } finally {
            if (key != null) ancestors.remove(key);
        }
    }

    public List<String> listScenarios() {
        List<String> paths = new ArrayList<>();
        collectScenarios(WorkspaceReader.readTree(WorkspaceArea.scenarios(scenariosRoot)), "", paths);
        return paths;
    }

    private void collectScenarios(List<FileTreeEntry> entries, String parent, List<String> paths) {
        for (FileTreeEntry entry : entries) {
            String path = parent.isEmpty() ? entry.getName() : parent + "/" + entry.getName();
            if (Boolean.TRUE.equals(entry.getIsScenario())) paths.add(path);
            else if (entry.getChildren() != null)
                collectScenarios(entry.getChildren(), path, paths);
        }
    }

    public String findMappingScenario(String relativePath) throws IOException {
        Path file = WorkspacePaths.resolve(WorkspaceArea.scenarios(scenariosRoot).getRoot(), relativePath, false);
        if (!SecureFileAccess.checkedAttributes(file).isRegularFile())
            throw new WorkspaceException(WorkspaceErrorCode.NOT_FILE, "The requested object is not a regular file");
        if (!file.getFileName().toString().endsWith(".json")) return null;
        return ScenarioPaths.mappingsScenario(scenariosRoot, file.getParent());
    }

    public void validateScenarioFileWrite(String relativePath) throws IOException {
        Path file = WorkspacePaths.resolve(WorkspaceArea.scenarios(scenariosRoot).getRoot(), relativePath, false);
        if (!SecureFileAccess.checkedAttributes(file).isRegularFile())
            throw new WorkspaceException(WorkspaceErrorCode.NOT_FILE, "The requested object is not a regular file");
        file.getFileSystem().provider().checkAccess(file, AccessMode.WRITE);
        file.getFileSystem().provider().checkAccess(file.getParent(), AccessMode.WRITE, AccessMode.EXECUTE);
    }

    public void writeScenarioFile(String relativePath, String content) throws IOException {
        fileWriter.writeFile(WorkspaceArea.scenarios(scenariosRoot), relativePath, content);
    }

    public ScenarioRenamePlan planScenarioRename(String relativePath, String newName) throws IOException {
        WorkspaceArea area = WorkspaceArea.scenarios(scenariosRoot);
        Path source = WorkspacePaths.targetPath(area.getRoot(), relativePath, false);
        for (String part : relativePath.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) {
                throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A non-empty object name is required in every path component");
            }
        }
        if (newName == null || newName.isBlank() || newName.equals(".") || newName.equals("..")
                || newName.indexOf('/') >= 0 || newName.indexOf('\\') >= 0
                || newName.matches("^[A-Za-z]:.*") || newName.chars().anyMatch(Character::isISOControl)) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "The new name must be one non-empty path component");
        }
        Path target;
        try {
            target = source.resolveSibling(newName);
        } catch (InvalidPathException invalid) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Invalid object name", invalid);
        }
        BasicFileAttributes attributes = SecureFileAccess.checkedAttributes(source);
        if (!attributes.isRegularFile() && !attributes.isDirectory()) {
            throw new WorkspaceException(WorkspaceErrorCode.NOT_FILE, "The requested object is not a regular file or directory");
        }
        if (attributes.isDirectory() && source.getFileName().toString().equals("mappings")) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A scenario's service mappings directory cannot be renamed");
        }
        try (SecureDirectoryStream<Path> parent = SecureFileAccess.openSecureDirectory(source.getParent())) {
            SecureFileAccess.requireAbsent(parent, target.getFileName());
            source.getFileSystem().provider().checkAccess(source.getParent(), AccessMode.WRITE, AccessMode.EXECUTE);
            if (attributes.isDirectory()) {
                // Preflight the moved subtree without following links or reading file contents.
                Files.walkFileTree(source, new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes entry) {
                        if (entry.isSymbolicLink())
                            throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
                        if (!entry.isRegularFile())
                            throw new WorkspaceException(WorkspaceErrorCode.NOT_FILE, "Unsupported filesystem object");
                        return FileVisitResult.CONTINUE;
                    }
                });
                // Promotion affects the whole parent, including sibling scenario subtrees.
                validateScenarioCreation(target, "directory");
            }

        }
        Path root = area.getRoot();
        return new ScenarioRenamePlan(WorkspacePaths.slashPath(root.relativize(source)), WorkspacePaths.slashPath(root.relativize(target)),
                attributes.isDirectory(), ScenarioPaths.mappingsScenario(root, attributes.isDirectory() ? source : source.getParent()));
    }

    public String renameScenarioObject(String relativePath, String newName) throws IOException {
        WorkspaceArea area = WorkspaceArea.scenarios(scenariosRoot);
        ScenarioRenamePlan plan = planScenarioRename(relativePath, newName);
        Path source = WorkspacePaths.targetPath(area.getRoot(), plan.getSource(), false);
        Path target = WorkspacePaths.targetPath(area.getRoot(), plan.getTarget(), false);
        try (SecureDirectoryStream<Path> parent = SecureFileAccess.openSecureDirectory(source.getParent())) {
            BasicFileAttributes attributes = parent.getFileAttributeView(source.getFileName(),
                    BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS).readAttributes();
            if (attributes.isSymbolicLink()) {
                throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
            }
            if (!attributes.isRegularFile() && !attributes.isDirectory()) {
                throw new WorkspaceException(WorkspaceErrorCode.NOT_FILE, "The requested object is not a regular file or directory");
            }
            SecureFileAccess.requireAbsent(parent, target.getFileName());
            // The Workspace lock protects API conflicts; external target creation can still race this move.
            parent.move(source.getFileName(), parent, target.getFileName());
        }
        return plan.getTarget();
    }

    void createScenarioObject(Path target, String type) throws IOException {
        try (SecureDirectoryStream<Path> parent = SecureFileAccess.openSecureDirectory(target.getParent())) {
            SecureFileAccess.requireAbsent(parent, target.getFileName());
            if (type.equals("file")) {
                try (SeekableByteChannel ignored = parent.newByteChannel(target.getFileName(),
                        Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS))) {
                    // Empty files become runtime mappings on their first valid PUT.
                }
            } else {
                Files.createDirectory(target);
                if (type.equals("scenario")) {
                    try {
                        Files.createDirectory(target.resolve("mappings"));
                    } catch (IOException | RuntimeException error) {
                        // Only remove our newly created directory if it is still empty.
                        try {
                            parent.deleteDirectory(target.getFileName());
                        } catch (IOException | RuntimeException cleanup) {
                            error.addSuppressed(cleanup);
                        }
                        throw error;
                    }
                }
            }
        }
    }

    public Path prepareScenarioCreation(String relativePath, String type) throws IOException {
        if (!"file".equals(type) && !"directory".equals(type) && !"scenario".equals(type)) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Expected file, directory or scenario");
        }

        WorkspaceArea area = WorkspaceArea.scenarios(scenariosRoot);
        Path target = WorkspacePaths.targetPath(area.getRoot(), relativePath, false);
        for (String part : relativePath.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) {
                throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A non-empty object name is required in every path component");
            }
        }
        SecureFileAccess.checkedAttributes(target.getParent());
        try (SecureDirectoryStream<Path> parent = SecureFileAccess.openSecureDirectory(target.getParent())) {
            SecureFileAccess.requireAbsent(parent, target.getFileName());
            validateScenarioCreation(target, type);
            target.getFileSystem().provider().checkAccess(target.getParent(), AccessMode.WRITE, AccessMode.EXECUTE);
        }
        return target;
    }

    private void validateScenarioCreation(Path target, String type) throws IOException {
        boolean scenario = type.equals("scenario");
        boolean mappings = !type.equals("file") && target.getFileName().toString().equals("mappings");
        if (!scenario && !mappings) return;
        if (scenario && mappings) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A scenario named mappings would create nested scenarios");
        }
        Path root = WorkspaceArea.scenarios(scenariosRoot).getRoot();
        if (mappings && target.getParent().equals(root)) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "The workspace root cannot become a scenario");
        }
        for (Path ancestor = target.getParent(); ancestor != null && ancestor.startsWith(root); ancestor = ancestor.getParent()) {
            BasicFileAttributes marker;
            try {
                marker = Files.readAttributes(ancestor.resolve("mappings"), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (NoSuchFileException absent) {
                continue;
            }
            if (marker.isSymbolicLink()) throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
            if (marker.isDirectory()) {
                throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A scenario or mappings directory cannot be created inside another scenario");
            }
        }
        if (mappings) {
            // Promoting a group must not turn its existing scenarios into nested ones.
            Files.walkFileTree(target.getParent(), new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                    if (!directory.equals(target.getParent()) && directory.getFileName().toString().equals("mappings")) {
                        throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "This group already contains descendant scenarios");
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (attributes.isSymbolicLink())
                        throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
                    return FileVisitResult.CONTINUE;
                }
            });
        }
    }

    public ScenarioDeletionPlan planScenarioDeletion(String relativePath) throws IOException {
        WorkspaceArea area = WorkspaceArea.scenarios(scenariosRoot);
        Path target = WorkspaceDeletion.targetForDeletion(area, relativePath);
        BasicFileAttributes attributes = SecureFileAccess.checkedAttributes(target);
        if (attributes.isDirectory()
                && target.getFileName().toString().equals("mappings")) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A scenario's service mappings directory cannot be deleted separately");
        }
        WorkspaceDeletion.validateTree(target);

        return new ScenarioDeletionPlan(target, WorkspacePaths.slashPath(area.getRoot().relativize(target)), Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS));
    }

    public void executeScenarioDeletion(ScenarioDeletionPlan plan) throws IOException {
        WorkspaceDeletion.deleteTree(plan.target);
    }
}
