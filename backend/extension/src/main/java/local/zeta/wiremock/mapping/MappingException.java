package local.zeta.wiremock.mapping;

import local.zeta.catalog.StubAddress;

public class MappingException extends RuntimeException {
    private final String sourcePath;
    private final StubAddress stubAddress;
    private final String diagnostic;

    public MappingException(String path, String reason, Throwable cause) {
        this(path, null, reason, cause, null);
    }

    MappingException(String path, StubAddress stubAddress, String reason, Throwable cause, String diagnostic) {
        super(path + ": " + reason, cause);
        this.sourcePath = path;
        this.stubAddress = stubAddress;
        this.diagnostic = diagnostic;
    }

    /** A public message supplied by the mapping preparer. */
    public String getDiagnostic() {
        return diagnostic;
    }

    public String getSourcePath() {
        return sourcePath;
    }

    /** Returns the failing Catalog address, or null for a legacy source path. */
    public StubAddress getStubAddress() {
        return stubAddress;
    }
}
