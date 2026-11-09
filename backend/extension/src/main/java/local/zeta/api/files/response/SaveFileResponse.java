package local.zeta.api.files.response;

public final class SaveFileResponse {
    private final boolean saved;
    private final boolean mappingUpdated;

    public SaveFileResponse(boolean saved, boolean mappingUpdated) {
        this.saved = saved;
        this.mappingUpdated = mappingUpdated;
    }

    public boolean isSaved() {
        return saved;
    }

    public boolean isMappingUpdated() {
        return mappingUpdated;
    }
}
