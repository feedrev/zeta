package local.zeta.wiremock.mapping;

public class MappingException extends RuntimeException {
    private final String sourcePath;
    public MappingException(String path, String reason, Throwable cause) {
        super(path + ": " + reason, cause);
        sourcePath = path;
    }
    public String getSourcePath() { return sourcePath; }
}
