package local.zeta.wiremock.mapping;

import local.zeta.catalog.address.StubAddress;

public class MappingException extends RuntimeException {
    private final StubAddress stubAddress;
    private final String diagnostic;

    MappingException(String path, StubAddress stubAddress, String reason, Throwable cause, String diagnostic) {
        super(path + ": " + reason, cause);
        this.stubAddress = stubAddress;
        this.diagnostic = diagnostic;
    }

    /** A public message supplied by the mapping preparer. */
    public String getDiagnostic() {
        return diagnostic;
    }

    public StubAddress getStubAddress() {
        return stubAddress;
    }
}
