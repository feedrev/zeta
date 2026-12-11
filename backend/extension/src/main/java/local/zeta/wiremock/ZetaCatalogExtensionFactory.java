package local.zeta.wiremock;

import com.github.tomakehurst.wiremock.extension.Extension;
import com.github.tomakehurst.wiremock.extension.ExtensionFactory;
import com.github.tomakehurst.wiremock.extension.WireMockServices;
import local.zeta.api.common.ZetaRequestGuard;
import local.zeta.catalog.Catalog;
import local.zeta.workspace.SecureFileAccess;

import java.io.IOException;
import java.nio.file.AccessMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.util.List;

/** ServiceLoader entry point for the dedicated Catalog image. */
public final class ZetaCatalogExtensionFactory implements ExtensionFactory {
    @Override
    public List<Extension> create(WireMockServices services) {
        Catalog catalog = Catalog.fromEnvironment(System.getenv());
        Path wireMockResponses = Path.of(services.getFiles().getPath()).toAbsolutePath();
        checkResponseAlias(catalog.responseRoot(), wireMockResponses);
        ZetaRequestGuard guard = new ZetaRequestGuard(System.getenv("ZETA_ALLOWED_ORIGINS"));
        return List.of(ZetaExtension.forCatalog(catalog, services.getAdmin()), guard);
    }

    private static void checkResponseAlias(Path catalogResponses, Path wireMockResponses) {
        try (SecureDirectoryStream<Path> ignored = SecureFileAccess.openSecureDirectory(wireMockResponses)) {
            wireMockResponses.getFileSystem().provider().checkAccess(wireMockResponses, AccessMode.READ, AccessMode.EXECUTE);
            if (!Files.isSameFile(catalogResponses, wireMockResponses)) {
                throw new IllegalStateException("WireMock response directory " + wireMockResponses
                        + " must point to the Catalog response directory " + catalogResponses);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Unable to verify the WireMock response directory " + wireMockResponses
                    + " against the Catalog response directory " + catalogResponses, failure);
        }
    }
}
