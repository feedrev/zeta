package local.zeta.api.files.request;

import local.zeta.api.common.InvalidRequestException;

import com.github.tomakehurst.wiremock.http.QueryParameter;
import com.github.tomakehurst.wiremock.http.Request;

public final class GetFileContentRequest {
    private final String path;

    GetFileContentRequest(String path) {
        this.path = path;
    }

    public static GetFileContentRequest from(Request request) {
        if (request.queryParameter("scope").isPresent()) {
            throw new InvalidRequestException("Select the filesystem area in the URL, not a scope parameter");
        }
        QueryParameter path = request.queryParameter("path");
        if (path.isPresent() && !path.isSingleValued()) {
            throw new InvalidRequestException("The path parameter must occur only once");
        }

        return new GetFileContentRequest(path.isPresent() ? path.firstValue() : "");
    }

    public String getPath() {
        return path;
    }
}
