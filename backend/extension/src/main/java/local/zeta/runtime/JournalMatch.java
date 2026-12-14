package local.zeta.runtime;

public enum JournalMatch {
    ALL, MATCHED, UNMATCHED;

    boolean accepts(boolean matched) {
        return this == ALL || (matched ? this == MATCHED : this == UNMATCHED);
    }
}
