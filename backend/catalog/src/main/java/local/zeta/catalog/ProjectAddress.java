package local.zeta.catalog;

import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

/** Address of a project within a Catalog. */
public final class ProjectAddress {
    private final String key;

    public ProjectAddress(String key) {
        if (!isValidKey(key)) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Invalid project name");
        }
        this.key = key;
    }

    public String getKey() {
        return key;
    }

    static boolean isValidKey(String key) {
        return key != null && !key.isEmpty()
                && !key.equals(".") && !key.equals("..")
                && !key.equals("mappings") && !key.equals("__files") && !key.startsWith(CatalogFiles.TEMPORARY_PREFIX)
                && !isSpace(key.codePointAt(0)) && !isSpace(key.codePointBefore(key.length()))
                && key.indexOf('/') < 0 && key.indexOf('\\') < 0 && !key.matches("^[A-Za-z]:.*")
                && !key.contains("{{")
                && key.codePoints().noneMatch(Character::isISOControl);
    }

    private static boolean isSpace(int character) {
        return Character.isWhitespace(character) || Character.isSpaceChar(character);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ProjectAddress && key.equals(((ProjectAddress) other).key);
    }

    @Override
    public int hashCode() {
        return key.hashCode();
    }
}
