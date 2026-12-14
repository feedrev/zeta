package local.zeta.api;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import local.zeta.catalog.mapping.CatalogMappingException;
import local.zeta.runtime.ScenarioException;
import local.zeta.runtime.ScenarioFailurePhase;
import local.zeta.wiremock.mapping.MappingException;
import local.zeta.workspace.WorkspaceException;

import java.util.Locale;
import java.util.Map;

/** Builds public diagnostics from known codes and explicitly public mapping details. */
final class CatalogError {
    private final int status;
    private final ObjectNode json;

    CatalogError(int status, String code, String message) {
        this(status, JsonNodeFactory.instance.objectNode().put("code", code).put("message", message));
    }

    int status() {
        return status;
    }

    ObjectNode json() {
        return json;
    }

    static CatalogError scenario(ScenarioException failure, Map<String, Object> result) {
        ScenarioFailurePhase phase = failure.getPhase();
        CatalogError error = scenarioError(failure, result);
        boolean confirmed = Boolean.TRUE.equals(result.get("saved")) || Boolean.TRUE.equals(result.get("changed"));
        boolean runtimeFailure = phase == ScenarioFailurePhase.APPLY
                || (confirmed && phase == ScenarioFailurePhase.PREPARE);
        if (runtimeFailure && error.status != 500) {
            error = new CatalogError(500, error.json);
        }
        if (phase != null) error.json.put("phase", phase.name().toLowerCase(Locale.ROOT));
        return error;
    }

    private CatalogError(int status, ObjectNode json) {
        this.status = status;
        this.json = json;
    }

    private static CatalogError scenarioError(ScenarioException failure, Map<String, Object> result) {
        if (failure.getPhase() == ScenarioFailurePhase.STOP) {
            return new CatalogError(500, "CLEANUP_FAILED", "Runtime cleanup failed. Retry stopping the scenario.");
        }
        if (unknown(result, "saved") || unknown(result, "changed")) {
            return new CatalogError(500, "FILE_OUTCOME_UNKNOWN", "The file change could not be confirmed. Read the object again.");
        }
        if (failure.getCause() instanceof MappingException) {
            return mapping((MappingException) failure.getCause());
        }
        WorkspaceException workspace = failure.getFileFailure();
        if (workspace != null && failure.getPhase() != ScenarioFailurePhase.APPLY) {
            return workspace(workspace, result.containsKey("saved"));
        }
        String code = failure.getCode().name();
        switch (failure.getCode()) {
            case MAPPING_ID_CHANGE:
                return new CatalogError(409, code, "The UUID of an installed mapping cannot be changed.");
            case MAPPING_ID_CONFLICT:
                return new CatalogError(409, code, "Another mapping in the active scenario uses this UUID.");
            case MAPPING_STATEFUL_EDIT_UNSUPPORTED:
                return new CatalogError(409, code, "Stop the scenario, save the mapping, then activate the scenario again.");
            case INVALID_MAPPING:
                return new CatalogError(422, code, "The mapping is not valid.");
            case ACTIVATION_FAILED:
                return new CatalogError(500, code, "The scenario could not be activated.");
            case MAPPING_APPLY_FAILED:
                return new CatalogError(500, code, "Runtime could not use the mapping.");
            case BODY_SAVE_FAILED:
                return new CatalogError(500, code, "The response body could not be saved.");
            case CATALOG_STRUCTURE_FAILED:
                return new CatalogError(500, code, "The Catalog operation failed.");
            default:
                return new CatalogError(500, "INTERNAL_ERROR", "Unable to process the Catalog request.");
        }
    }

    private static boolean unknown(Map<String, Object> result, String flag) {
        return result.containsKey(flag) && result.get(flag) == null;
    }

    private static CatalogError mapping(MappingException failure) {
        String message = failure.getDiagnostic();
        if (failure.getCause() instanceof CatalogMappingException) {
            message = ((CatalogMappingException) failure.getCause()).getDiagnostic();
        }
        CatalogError error = new CatalogError(422, "INVALID_MAPPING",
                message == null ? "The mapping is not valid." : message);
        if (failure.getStubAddress() != null) {
            error.json.set("address", CatalogAddresses.json(failure.getStubAddress()));
        }
        return error;
    }

    static CatalogError workspace(WorkspaceException failure, boolean savingDocument) {
        String code = failure.getProblem().name();
        switch (failure.getProblem()) {
            case INVALID_PATH:
                return new CatalogError(400, code, "The Catalog address or name is not valid for this operation.");
            case FORBIDDEN_PATH:
            case ACCESS_DENIED:
                return new CatalogError(403, code, "Access to the requested Catalog object is denied.");
            case NOT_FOUND:
                return new CatalogError(404, code, "The requested Catalog object was not found.");
            case ALREADY_EXISTS:
                return new CatalogError(409, code, "A Catalog object already exists at the destination.");
            case NOT_DIRECTORY:
            case NOT_FILE:
                return new CatalogError(409, code, "The object at the requested address has an unexpected type.");
            case FILE_TOO_LARGE:
                return new CatalogError(savingDocument ? 413 : 422, code, "The document exceeds the configured file size limit.");
            case SCENARIO_LIMIT_EXCEEDED:
                return new CatalogError(422, code, "The scenario exceeds a configured limit for mappings or response bodies.");
            case UNSUPPORTED_TEXT:
                return new CatalogError(422, code, "The document contains unsupported text.");
            case DAMAGED_SCENARIO:
                return new CatalogError(422, code, "The scenario is damaged.");
            case DAMAGED_STUB:
                return new CatalogError(422, code, "The stub is damaged.");
            case INVALID_MAPPING:
                String message = failure instanceof CatalogMappingException
                        ? ((CatalogMappingException) failure).getDiagnostic() : "The mapping is not valid.";
                return new CatalogError(422, code, message);
            case IO_ERROR:
            case ROLLBACK_FAILED:
            case CLEANUP_FAILED:
                return new CatalogError(500, code, "A Catalog filesystem operation failed.");
            default:
                return new CatalogError(500, "INTERNAL_ERROR", "Unable to process the Catalog request.");
        }
    }
}
