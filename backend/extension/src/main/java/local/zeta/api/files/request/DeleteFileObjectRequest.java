package local.zeta.api.files.request;

import local.zeta.api.common.InvalidRequestException;

import com.github.tomakehurst.wiremock.http.QueryParameter;
import com.github.tomakehurst.wiremock.http.Request;

public final class DeleteFileObjectRequest {
    private final String path;

    DeleteFileObjectRequest(String path) {
        this.path = path;
    }

    public static DeleteFileObjectRequest from(Request request) {
        if (request.queryParameter("scope").isPresent()) {
            throw new InvalidRequestException("Select the filesystem area in the URL, not a scope parameter");
        }
        QueryParameter path = request.queryParameter("path");
        if (!path.isPresent() || !path.isSingleValued()) {
            throw new InvalidRequestException("The path parameter must occur exactly once");
        }
        if (request.getBody() != null && request.getBody().length != 0) {
            throw new InvalidRequestException("DELETE accepts path in the query string and no request body");
        }

        return new DeleteFileObjectRequest(path.firstValue());
    }

    public String getPath() {
        return path;
    }
}
