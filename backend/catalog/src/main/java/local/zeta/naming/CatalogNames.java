package local.zeta.naming;

public final class CatalogNames {
    public static final String SCENARIOS = "scenarios";
    public static final String LIBRARY = "library";
    public static final String MAPPINGS = "mappings";
    public static final String BODY_FILES = "__files";
    public static final String MAPPING_SUFFIX = ".json";
    public static final String BODY_SUFFIX = ".body";
    public static final String TEMPORARY_PREFIX = ".zeta-";
    public static final String TEMPORARY_SUFFIX = ".tmp";

    private CatalogNames() {}

    public static boolean isValidSegment(String segment) {
        return segment != null && !segment.isEmpty()
                && !segment.equals(".") && !segment.equals("..")
                && !segment.equals(MAPPINGS) && !segment.equals(BODY_FILES) && !segment.startsWith(TEMPORARY_PREFIX)
                && !isSpace(segment.codePointAt(0)) && !isSpace(segment.codePointBefore(segment.length()))
                && segment.indexOf('/') < 0 && segment.indexOf('\\') < 0 && !segment.matches("^[A-Za-z]:.*")
                && !segment.contains("{{")
                && segment.codePoints().noneMatch(Character::isISOControl);
    }

    private static boolean isSpace(int character) {
        return Character.isWhitespace(character) || Character.isSpaceChar(character);
    }
}
