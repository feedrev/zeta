package local.zeta.runtime;

import local.zeta.catalog.Catalog;
import local.zeta.catalog.ProjectAddress;
import local.zeta.catalog.ScenarioAddress;
import local.zeta.catalog.ScenarioGroupAddress;
import local.zeta.catalog.StubAddress;
import local.zeta.catalog.StubGroupAddress;

import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Programmatic structural operations. The owning service serializes Catalog and Runtime changes.
 * Results (including those on ScenarioException) report changed, stopRequired, stopped,
 * reactivationRequired and reactivated. A null changed flag denotes an unknown Catalog outcome.
 * A fileError or fileWarning is independent of any Runtime failure carried by ScenarioException.
 * A fileWarning reports a confirmed change. The address, when available, identifies the result object.
 * Successful results include state; exceptions expose the final state through getState().
 */
public final class CatalogStructure {
    private final Catalog catalog;
    private final ZetaService service;

    CatalogStructure(Catalog catalog, ZetaService service) {
        this.catalog = catalog;
        this.service = service;
    }

    public Map<String, Object> createProject(ProjectAddress project) {
        return change(() -> catalog.createProject(project));
    }

    public Map<String, Object> renameProject(ProjectAddress project, ProjectAddress destination) {
        return stopBefore(active -> project.equals(active.getProject()),
                () -> catalog.validateProjectRename(project, destination),
                () -> catalog.renameProject(project, destination));
    }

    public Map<String, Object> deleteProject(ProjectAddress project) {
        return stopBefore(active -> project.equals(active.getProject()),
                () -> catalog.validateProjectDeletion(project),
                deletion(project, () -> catalog.deleteProject(project)));
    }

    public Map<String, Object> createScenario(ScenarioGroupAddress parent, String name) {
        return change(() -> catalog.createScenario(parent, name));
    }

    public Map<String, Object> createScenarioGroup(ScenarioGroupAddress parent, String name) {
        return change(() -> catalog.createScenarioGroup(parent, name));
    }

    public Map<String, Object> renameScenario(ScenarioAddress scenario, String name) {
        return stopBefore(scenario::equals, () -> catalog.validateScenarioRename(scenario, name),
                () -> catalog.renameScenario(scenario, name));
    }

    public Map<String, Object> renameScenarioGroup(ScenarioGroupAddress group, String name) {
        return stopBefore(active -> contains(group, active), () -> catalog.validateScenarioGroupRename(group, name),
                () -> catalog.renameScenarioGroup(group, name));
    }

    public Map<String, Object> moveScenario(ScenarioAddress scenario, ScenarioGroupAddress parent, String name) {
        return stopBefore(scenario::equals, () -> catalog.validateScenarioMove(scenario, parent, name),
                () -> catalog.moveScenario(scenario, parent, name));
    }

    public Map<String, Object> moveScenarioGroup(ScenarioGroupAddress group, ScenarioGroupAddress parent, String name) {
        return stopBefore(active -> contains(group, active),
                () -> catalog.validateScenarioGroupMove(group, parent, name),
                () -> catalog.moveScenarioGroup(group, parent, name));
    }

    public Map<String, Object> copyScenario(ScenarioAddress scenario, ScenarioGroupAddress parent, String name) {
        return change(() -> catalog.copyScenario(scenario, parent, name));
    }

    public Map<String, Object> copyScenarioGroup(ScenarioGroupAddress group, ScenarioGroupAddress parent, String name) {
        return change(() -> catalog.copyScenarioGroup(group, parent, name));
    }

    public Map<String, Object> deleteScenario(ScenarioAddress scenario) {
        return stopBefore(scenario::equals, () -> catalog.validateScenarioDeletion(scenario),
                deletion(scenario, () -> catalog.deleteScenario(scenario)));
    }

    public Map<String, Object> deleteScenarioGroup(ScenarioGroupAddress group) {
        return stopBefore(active -> contains(group, active), () -> catalog.validateScenarioGroupDeletion(group),
                deletion(group, () -> catalog.deleteScenarioGroup(group)));
    }

    public Map<String, Object> createStub(StubGroupAddress parent, String name) {
        return reactivateAfter(parent.getScenario()::equals, () -> catalog.createStub(parent, name));
    }

    public Map<String, Object> createStubGroup(StubGroupAddress parent, String name) {
        return reactivateAfter(parent.getScenario()::equals, () -> catalog.createStubGroup(parent, name));
    }

    public Map<String, Object> renameStub(StubAddress stub, String name) {
        return reactivateAfter(stub.getScenario()::equals, () -> catalog.renameStub(stub, name));
    }

    public Map<String, Object> renameStubGroup(StubGroupAddress group, String name) {
        return reactivateAfter(group.getScenario()::equals, () -> catalog.renameStubGroup(group, name));
    }

    public Map<String, Object> moveStub(StubAddress stub, StubGroupAddress parent, String name) {
        return reactivateAfter(active -> active.equals(stub.getScenario()) || active.equals(parent.getScenario()),
                () -> catalog.moveStub(stub, parent, name));
    }

    public Map<String, Object> moveStubGroup(StubGroupAddress group, StubGroupAddress parent, String name) {
        return reactivateAfter(active -> active.equals(group.getScenario()) || active.equals(parent.getScenario()),
                () -> catalog.moveStubGroup(group, parent, name));
    }

    public Map<String, Object> copyStub(StubAddress stub, StubGroupAddress parent, String name) {
        return reactivateAfter(parent.getScenario()::equals, () -> catalog.copyStub(stub, parent, name));
    }

    public Map<String, Object> copyStubGroup(StubGroupAddress group, StubGroupAddress parent, String name) {
        return reactivateAfter(parent.getScenario()::equals, () -> catalog.copyStubGroup(group, parent, name));
    }

    public Map<String, Object> deleteStub(StubAddress stub) {
        return reactivateAfter(stub.getScenario()::equals, deletion(stub, () -> catalog.deleteStub(stub)));
    }

    public Map<String, Object> deleteStubGroup(StubGroupAddress group) {
        return reactivateAfter(group.getScenario()::equals, deletion(group, () -> catalog.deleteStubGroup(group)));
    }

    private Map<String, Object> change(Supplier<?> mutation) {
        return service.changeCatalogStructure(active -> false, null, mutation);
    }

    private Map<String, Object> stopBefore(Predicate<ScenarioAddress> affected, Runnable validation,
                                           Supplier<?> mutation) {
        return service.changeCatalogStructure(affected, validation, mutation);
    }

    private Map<String, Object> reactivateAfter(Predicate<ScenarioAddress> affected, Supplier<?> mutation) {
        return service.changeCatalogStructure(affected, null, mutation);
    }

    private static boolean contains(ScenarioGroupAddress group, ScenarioAddress scenario) {
        if (!group.getProject().equals(scenario.getProject())) return false;
        String path = group.getPath();
        return path.isEmpty() || scenario.getPath().equals(path) || scenario.getPath().startsWith(path + "/");
    }

    private static Supplier<?> deletion(Object address, Runnable mutation) {
        return () -> {
            mutation.run();
            return address;
        };
    }
}
