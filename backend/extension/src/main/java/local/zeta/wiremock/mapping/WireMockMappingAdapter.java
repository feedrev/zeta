package local.zeta.wiremock.mapping;

import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;

import java.util.Optional;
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

    public Optional<StubMapping> findInstalledMapping(UUID id, String bodyFileName) {
        var result = admin.getStubMapping(id);
        if (!result.isPresent()) return Optional.empty();
        StubMapping mapping = result.getItem();
        boolean matches = id.equals(mapping.getId()) && !mapping.shouldBePersisted() && mapping.getResponse() != null
                && mapping.getResponse().specifiesBodyFile()
                && bodyFileName.equals(mapping.getResponse().getBodyFileName());
        return matches ? Optional.of(mapping) : Optional.empty();
    }

    public void edit(PreparedMapping mapping) {
        admin.editStubMapping(mapping.getMapping());
    }

    public void remove(UUID id) {
        admin.removeStubMapping(id);
    }
}
