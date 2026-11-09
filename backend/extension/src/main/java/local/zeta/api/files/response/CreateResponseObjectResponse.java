package local.zeta.api.files.response;

public final class CreateResponseObjectResponse {
    private final String path;
    private final String type;

    public CreateResponseObjectResponse(String path, String type) {
        this.path = path;
        this.type = type;
    }

    public String getPath() {
        return path;
    }

    public String getType() {
        return type;
    }
}
