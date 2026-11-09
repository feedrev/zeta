package local.zeta.api.files.response;

import local.zeta.workspace.FileTreeEntry;

import java.util.List;

public final class GetFilesTreeResponse {
    private final List<FileTreeEntry> entries;

    public GetFilesTreeResponse(List<FileTreeEntry> entries) {
        this.entries = List.copyOf(entries);
    }

    public static GetFilesTreeResponse from(List<FileTreeEntry> entries) {
        return new GetFilesTreeResponse(entries);
    }

    public List<FileTreeEntry> getEntries() {
        return entries;
    }
}
