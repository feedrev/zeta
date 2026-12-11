package local.zeta.runtime;

public enum JournalMatch {
    ALL, MATCHED, UNMATCHED;

    public static JournalMatch fromUnmatchedOnly(boolean unmatchedOnly) {
        return unmatchedOnly ? UNMATCHED : ALL;
    }

    boolean accepts(boolean matched) {
        return this == ALL || (matched ? this == MATCHED : this == UNMATCHED);
    }
}
