package local.zeta.api.files.response;

import java.util.Objects;

public final class GetFileContentResponse {
    private final String content;

    public GetFileContentResponse(String content) {
        this.content = Objects.requireNonNull(content);
    }

    public String getContent() {
        return content;
    }
}
