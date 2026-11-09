package local.zeta.api.files.routes;

import local.zeta.api.common.InvalidRequestException;

import com.github.tomakehurst.wiremock.http.Request;

final class FileRequestValidation {
    private FileRequestValidation() {}

    static void validateTree(Request request) {
        if (request.queryParameter("scope").isPresent()) {
            throw new InvalidRequestException("Select the filesystem area in the URL, not a scope parameter");
        }
        if (request.queryParameter("path").isPresent()) {
            throw new InvalidRequestException("Tree requests start at the area root and do not accept path");
        }
    }
}
