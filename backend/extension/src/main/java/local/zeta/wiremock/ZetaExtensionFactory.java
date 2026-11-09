package local.zeta.wiremock;

import com.github.tomakehurst.wiremock.extension.Extension;
import com.github.tomakehurst.wiremock.extension.ExtensionFactory;
import com.github.tomakehurst.wiremock.extension.WireMockServices;
import local.zeta.api.common.ZetaRequestGuard;
import local.zeta.workspace.WorkspaceService;
import java.util.List;
import java.util.Map;

public final class ZetaExtensionFactory implements ExtensionFactory {
    private final Map<String, String> environment;

    public ZetaExtensionFactory() { this(System.getenv()); }

    ZetaExtensionFactory(Map<String, String> environment) {
        this.environment = Map.copyOf(environment);
    }

    @Override
    public List<Extension> create(WireMockServices services) {
        ZetaRequestGuard guard = new ZetaRequestGuard(environment.get("ZETA_ALLOWED_ORIGINS"));
        return List.of(new ZetaExtension(WorkspaceService.fromEnvironment(environment), services.getAdmin()), guard);
    }
}
