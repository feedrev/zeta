package local.zeta.journal;

public enum JournalMatch {
    ALL, MATCHED, UNMATCHED;

    boolean accepts(boolean matched) {
        return this == ALL || (matched ? this == MATCHED : this == UNMATCHED);
    }
}
