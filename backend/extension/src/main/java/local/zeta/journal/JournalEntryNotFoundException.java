package local.zeta.journal;

public final class JournalEntryNotFoundException extends RuntimeException {
    JournalEntryNotFoundException(String message) {
        super(message);
    }
}
