package dev.strategos.core.arch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClasspathRoots;
import static org.junit.platform.launcher.TagFilter.includeTags;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

/** Discover the same tag as slowTest without running it. A new slow class must enter the CI partition. */
class SlowShardTest {
    @Test
    void everySlowClassIsAssignedExactlyOnce() throws IOException, URISyntaxException {
        var root = Path.of(SlowShardTest.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());
        var request = LauncherDiscoveryRequestBuilder.request()
                .selectors(selectClasspathRoots(Set.of(root)))
                .filters(includeTags("slow"))
                .build();
        var plan = LauncherFactory.create().discover(request);
        var discovered = new TreeSet<String>();
        for (var engine : plan.getRoots()) {
            for (var node : plan.getDescendants(engine)) {
                if (node.getSource().orElse(null) instanceof ClassSource source) {
                    discovered.add(source.getClassName());
                }
            }
        }

        Path file = Path.of(System.getProperty("strategos.repoRoot"), "core", "slow-shards.json");
        var shards = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        assertThat(shards.keySet()).containsExactlyInAnyOrder("1", "2", "3", "4", "5", "6");
        var assigned = new ArrayList<String>();
        for (var key : shards.keySet()) {
            var classes = shards.getAsJsonObject(key).keySet();
            assertThat(classes).isNotEmpty();
            assigned.addAll(classes);
        }
        assertThat(discovered).isNotEmpty();
        assertThat(assigned).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(discovered);
    }
}
