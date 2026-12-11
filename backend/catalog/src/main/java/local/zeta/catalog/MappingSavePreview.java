package local.zeta.catalog;

/** Managed response names for a mapping that has passed Catalog's storage checks. */
public final class MappingSavePreview {
    private final String bodyFileName;
    private final String wireMockKey;

    MappingSavePreview(String bodyFileName, String wireMockKey) {
        this.bodyFileName = bodyFileName;
        this.wireMockKey = wireMockKey;
    }

    public String getBodyFileName() {
        return bodyFileName;
    }

    public String getWireMockKey() {
        return wireMockKey;
    }
}
