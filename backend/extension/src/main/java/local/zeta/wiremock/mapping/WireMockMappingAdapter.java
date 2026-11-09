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

    public void edit(PreparedMapping mapping) {
        admin.editStubMapping(mapping.getMapping());
    }

    public void remove(UUID id) {
        admin.removeStubMapping(id);
    }
}
