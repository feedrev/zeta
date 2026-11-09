package local.zeta.api.files.response;

import java.util.Objects;

public final class RenameFileObjectResponse {
    private final String path;

    public RenameFileObjectResponse(String path) {
        this.path = Objects.requireNonNull(path);
    }

    public String getPath() {
        return path;
    }
}
