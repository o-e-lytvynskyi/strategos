package dev.strategos.mod.server.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.strategos.core.sim.journal.JournalFormat;
import dev.strategos.mod.server.match.MatchRefusedException;
import dev.strategos.mod.server.match.MatchSpace;
import dev.strategos.mod.server.match.OfflineMatchFixture;
import dev.strategos.mod.server.persist.DiskJournalFixture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JournalSaveCommandTest {
    @Test
    void protectsRecorderNamesAndWarnsOnAnIncompleteAutomaticArchive(@TempDir Path dir) throws IOException {
        var registry = OfflineMatchFixture.registry(dir);
        var space = new MatchSpace(Level.OVERWORLD, new BlockPos(0, 4, 0), 16, 16, 4, 15);
        var match = OfflineMatchFixture.registerCreated(registry, space);
        OfflineMatchFixture.activate(match);
        OfflineMatchFixture.stepReveal(match, true);
        for (String name : new String[] {"match-1", "match-1-saved", "match-1-2"}) {
            assertThatThrownBy(() -> MatchCommands.saveJournal(registry, match, dir, name))
                    .isInstanceOf(MatchRefusedException.class)
                    .hasMessageContaining("reserved");
            assertThat(dir.resolve(name + ".strj")).doesNotExist();
        }

        assertThat(MatchCommands.saveJournal(registry, match, dir, "manual")).doesNotContain("Warning");
        Path temp = Files.createDirectory(dir.resolve("match-1.strj.tmp"));
        Files.createFile(temp.resolve("blocks-the-write"));
        try (var journal = DiskJournalFixture.open(dir.resolve("match-1.strj"))) {
            OfflineMatchFixture.trackJournal(registry, match, journal);
            journal.write(1, new byte[] {1});
            journal.flush();
            assertThat(MatchCommands.saveJournal(registry, match, dir, "match-final"))
                    .contains("automatic replay archive is incomplete");
            var export = JournalFormat.decode(Files.readAllBytes(dir.resolve("match-final.strj")));
            assertThat(export.journal().lastTick()).isEqualTo(match.tick());
        }
    }
}
