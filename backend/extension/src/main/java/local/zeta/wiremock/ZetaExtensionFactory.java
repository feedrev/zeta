package local.zeta.wiremock;

import com.github.tomakehurst.wiremock.extension.Extension;
import com.github.tomakehurst.wiremock.extension.ExtensionFactory;
import com.github.tomakehurst.wiremock.extension.WireMockServices;
import local.zeta.api.common.ZetaRequestGuard;
import local.zeta.catalog.Catalog;
import local.zeta.workspace.WorkspaceService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

public final class ZetaExtensionFactory implements ExtensionFactory {
    private final Map<String, String> environment;

    public ZetaExtensionFactory() { this(System.getenv()); }

    ZetaExtensionFactory(Map<String, String> environment) {
        this.environment = Map.copyOf(environment);
    }

    /** Supplies the Catalog extension to the caller during explicit WireMock factory registration. */
    public static ExtensionFactory forCatalog(Catalog catalog, Consumer<ZetaExtension> onCreated) {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(onCreated, "onCreated");
        return services -> {
            ZetaRequestGuard guard = new ZetaRequestGuard(System.getenv("ZETA_ALLOWED_ORIGINS"));
            ZetaExtension extension = ZetaExtension.forCatalog(catalog, services.getAdmin());
            onCreated.accept(extension);
            return List.of(extension, guard);
        };
    }

    @Override
    public List<Extension> create(WireMockServices services) {
        ZetaRequestGuard guard = new ZetaRequestGuard(environment.get("ZETA_ALLOWED_ORIGINS"));
        return List.of(new ZetaExtension(WorkspaceService.fromEnvironment(environment), services.getAdmin()), guard);
    }
}
