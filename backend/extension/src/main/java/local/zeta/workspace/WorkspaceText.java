package local.zeta.workspace;

public final class WorkspaceText {
    private WorkspaceText() {}

    public static void validate(String content) {
        for (int i = 0; i < content.length(); i++) {
            char character = content.charAt(i);

            if (Character.isISOControl(character)
                    && character != '\t'
                    && character != '\n'
                    && character != '\r') {
                throw new WorkspaceException(
                        WorkspaceErrorCode.UNSUPPORTED_TEXT,
                        "The content contains binary control characters");
            }
        }
    }
}