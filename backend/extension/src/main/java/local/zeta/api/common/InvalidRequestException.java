package local.zeta.api.common;

public final class InvalidRequestException extends RuntimeException {
    private final int status;
    private final String code;

    public InvalidRequestException(String message) {
        this(400, "INVALID_REQUEST", message);
    }

    InvalidRequestException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    int getStatus() {
        return status;
    }

    String getCode() {
        return code;
    }
}
