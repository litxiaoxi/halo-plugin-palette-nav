package cn.litx.palettenav.service;

/**
 * Thrown when an update carries a stale {@code metadata.version}.
 *
 * <p>The MCP tools map this to {@code VERSION_CONFLICT} so an agent can re-read the
 * resource and retry instead of overwriting a concurrent console edit.</p>
 */
public class NavConflictException extends RuntimeException {

    public NavConflictException(String message) {
        super(message);
    }
}
