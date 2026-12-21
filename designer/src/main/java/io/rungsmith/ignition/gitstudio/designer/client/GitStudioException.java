package io.rungsmith.ignition.gitstudio.designer.client;

/**
 * Raised when the Gateway reports a failure for a read-style RPC (overview, status, graph, ...)
 * or when a response cannot be decoded.
 */
public final class GitStudioException extends RuntimeException {
    private final String code;

    public GitStudioException(String message) {
        this(message, "ERROR", null);
    }

    public GitStudioException(String message, String code, Throwable cause) {
        super(message, cause);
        this.code = code == null ? "ERROR" : code;
    }

    public String code() {
        return code;
    }
}
