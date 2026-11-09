package local.zeta.api.lifecycle.response;

final class InstalledMappingResponse {
    private final String id;
    private final String sourcePath;

    InstalledMappingResponse(String id, String sourcePath) {
        this.id = id;
        this.sourcePath = sourcePath;
    }

    public String getId() {
        return id;
    }

    public String getSourcePath() {
        return sourcePath;
    }
}
