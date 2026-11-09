package local.zeta.runtime;

public final class JournalEntryNotFoundException extends RuntimeException {
    JournalEntryNotFoundException(String message) {
        super(message);
    }
}
