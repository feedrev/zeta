package local.zeta.wiremock;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import local.zeta.workspace.WorkspaceReader;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

public class WorkspaceReaderTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void scenarioBudgetCountsActualBytesAcrossStreamsIncludingBomAndMultibyteUtf8() throws Exception {
        local.zeta.workspace.ScenarioMappingBudget budget = new local.zeta.workspace.ScenarioMappingBudget(9);
        byte[] first = "\uFEFFж".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(5, first.length);
        assertEquals("\uFEFFж", WorkspaceReader.readText(new ByteArrayInputStream(first), 8, budget));
        assertEquals("😀", WorkspaceReader.readText(new ByteArrayInputStream(
                "😀".getBytes(java.nio.charset.StandardCharsets.UTF_8)), 8, budget));
        ByteArrayInputStream input = new ByteArrayInputStream(new byte[] {(byte) 0xFF, 1, 2});
        WorkspaceException failure = assertThrows(WorkspaceException.class,
                () -> WorkspaceReader.readText(input, 8, budget));
        assertEquals(WorkspaceErrorCode.SCENARIO_LIMIT_EXCEEDED, failure.getProblem());
        assertEquals(2, input.available());
    }

    @Test public void scenarioBudgetStopsGrowingStreamAtRemainingBytesPlusOneBeforeDecoding() throws Exception {
        Path file = temporary.newFile("scenario-growing.json").toPath();
        Files.writeString(file, "1234");
        local.zeta.workspace.ScenarioMappingBudget budget = new local.zeta.workspace.ScenarioMappingBudget(4);
        try (InputStream input = Files.newInputStream(file)) {
            Files.write(file, new byte[] {(byte) 0xFF, 6, 7}, StandardOpenOption.APPEND);
            WorkspaceException failure = assertThrows(WorkspaceException.class,
                    () -> WorkspaceReader.readText(input, 16, budget));
            assertEquals(WorkspaceErrorCode.SCENARIO_LIMIT_EXCEEDED, failure.getProblem());
            assertEquals(6, input.read());
        }
    }

    @Test public void perFileLimitStillAppliesWhenScenarioBudgetIsLarger() {
        local.zeta.workspace.ScenarioMappingBudget budget = new local.zeta.workspace.ScenarioMappingBudget(100);
        ByteArrayInputStream input = new ByteArrayInputStream(new byte[10]);
        WorkspaceException failure = assertThrows(WorkspaceException.class,
                () -> WorkspaceReader.readText(input, 4, budget));
        assertEquals(WorkspaceErrorCode.FILE_TOO_LARGE, failure.getProblem());
        assertEquals(5, input.available());
    }

    @Test public void rejectsGrowthAfterTheSizeCheckAndOpeningTheStream() throws Exception {
        Path file = temporary.newFile("growing.txt").toPath();
        Files.writeString(file, "1234");
        assertEquals(4, Files.size(file));
        try (InputStream input = Files.newInputStream(file)) {
            Files.write(file, new byte[] {(byte) 0xFF}, StandardOpenOption.APPEND);
            WorkspaceException failure = assertThrows(WorkspaceException.class,
                    () -> WorkspaceReader.readText(input, 4));
            assertEquals(WorkspaceErrorCode.FILE_TOO_LARGE, failure.getProblem());
        }
    }

    @Test public void readsAtMostOneExtraByteAndChecksSizeBeforeUtf8Decoding() {
        ByteArrayInputStream input = new ByteArrayInputStream(new byte[] {
                (byte) 0xFF, 1, 2, 3, 4, 5, 6, 7});
        WorkspaceException failure = assertThrows(WorkspaceException.class,
                () -> WorkspaceReader.readText(input, 4));
        assertEquals(WorkspaceErrorCode.FILE_TOO_LARGE, failure.getProblem());
        assertEquals(3, input.available());
    }
}
