package local.zeta.wiremock.mapping;

import com.github.tomakehurst.wiremock.core.Admin;

import java.util.UUID;

public final class WireMockMappingAdapter {
    private final Admin admin;

    public WireMockMappingAdapter(Admin admin) {
        this.admin = admin;
    }

    public void resetMappings() {
        admin.resetMappings();
    }

    public void resetRequests() {
        admin.resetRequests();
    }

    public void add(PreparedMapping mapping) {
        admin.addStubMapping(mapping.getMapping());
    }

    public boolean isInstalled(UUID id, String bodyFileName) {
        var result = admin.getStubMapping(id);
        if (!result.isPresent()) return false;
        var mapping = result.getItem();
        return id.equals(mapping.getId()) && !mapping.shouldBePersisted() && mapping.getResponse() != null
                && mapping.getResponse().specifiesBodyFile()
                && bodyFileName.equals(mapping.getResponse().getBodyFileName());
    }

    public void edit(PreparedMapping mapping) {
        admin.editStubMapping(mapping.getMapping());
    }

    public void remove(UUID id) {
        admin.removeStubMapping(id);
    }
}
