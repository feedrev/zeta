package local.zeta.wiremock.mapping;

import com.github.tomakehurst.wiremock.stubbing.StubMapping;

import java.util.UUID;

public class PreparedMapping {
    private final String sourcePath;
    private final StubMapping mapping;
    private final UUID declaredId;

    public PreparedMapping(String sourcePath, StubMapping mapping, UUID declaredId) {
        this.sourcePath = sourcePath;
        this.mapping = mapping;
        this.declaredId = declaredId;
    }

    public UUID getDeclaredId() {
        return declaredId;
    }

    public String getSourcePath() {
        return sourcePath;
    }

    public StubMapping getMapping() {
        return mapping;
    }

    public UUID getId() {
        return mapping.getId();
    }

    public void setId(UUID id) {
        mapping.setId(id);
    }
}