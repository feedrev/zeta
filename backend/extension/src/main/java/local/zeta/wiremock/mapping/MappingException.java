package local.zeta.wiremock.mapping;

import local.zeta.catalog.StubAddress;

public class MappingException extends RuntimeException {
    private final String sourcePath;
    private final StubAddress stubAddress;

    public MappingException(String path, String reason, Throwable cause) {
        this(path, null, reason, cause);
    }

    MappingException(String path, StubAddress stubAddress, String reason, Throwable cause) {
        super(path + ": " + reason, cause);
        this.sourcePath = path;
        this.stubAddress = stubAddress;
    }

    public String getSourcePath() {
        return sourcePath;
    }

    /** Returns the failing Catalog address, or null for a legacy source path. */
    public StubAddress getStubAddress() {
        return stubAddress;
    }
}
