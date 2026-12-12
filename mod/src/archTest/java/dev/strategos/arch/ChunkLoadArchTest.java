package dev.strategos.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.lang.ArchRule;
import dev.strategos.mod.server.world.archfixture.ChunkLoadFixtures;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * M13 T7 (PATH-13): navigation, block writing, fog, tick and match code never force-load chunks synchronously via {@code
 * getChunk}, {@code getChunkAt}, {@code setBlock}, or the readers that call {@code getChunk} ({@code getBlockState},
 * {@code getFluidState}, {@code getBlockEntity}: a {@code getBlockState} in the output applier waited on a chunk and ran
 * other chunks' load tasks inside its call, M13 T16b). Only {@code BlockWriter}'s loaded-chunk path, {@code MapImporter}
 * (whose maps hold tickets), {@code MapExporter} (a command) and {@code Pregeneration} (T9) are exempt.
 */
class ChunkLoadArchTest {
    private static final JavaClasses SHIPPED = ArchClasses.load();

    private static final Set<String> LEVEL_OWNERS = Set.of(
            "net.minecraft.world.level.Level",
            "net.minecraft.world.level.BlockGetter",
            "net.minecraft.server.level.ServerLevel",
            "net.minecraft.world.level.LevelReader",
            "net.minecraft.world.level.LevelAccessor",
            "net.minecraft.world.level.LevelWriter");

    private static final Set<String> CACHE_OWNERS =
            Set.of("net.minecraft.server.level.ServerChunkCache", "net.minecraft.world.level.chunk.ChunkSource");

    static final ArchRule CHUNK_LOADS_ONLY_THROUGH_TICKETS = noClasses()
            .that()
            .resideInAnyPackage(
                    "dev.strategos.mod.server.world..",
                    "dev.strategos.mod.server.body..",
                    "dev.strategos.mod.server.fog..",
                    "dev.strategos.mod.server.tick..",
                    "dev.strategos.mod.server.match..")
            .should()
            .callMethodWhere(DescribedPredicate.describe(
                    "a synchronous chunk-loading call (Level#getChunk, Level#getChunkAt, ServerChunkCache#getChunk, Level#setBlock, or Level#getBlockState, getFluidState, getBlockEntity)",
                    ChunkLoadArchTest::isForbiddenCall))
            .because("only chunk tickets, Pregeneration and MapImporter may load chunks (PATH-13)");

    private static boolean isForbiddenCall(JavaMethodCall call) {
        if (isExemptOrigin(call.getOriginOwner(), call.getName())) {
            return false;
        }
        String owner = call.getTargetOwner().getName();
        String name = call.getName();
        if (LEVEL_OWNERS.contains(owner)) {
            return name.equals("getChunk")
                    || name.equals("getChunkAt")
                    || name.equals("setBlock")
                    || name.equals("getBlockState")
                    || name.equals("getFluidState")
                    || name.equals("getBlockEntity");
        }
        if (CACHE_OWNERS.contains(owner)) {
            return name.equals("getChunk");
        }
        return false;
    }

    private static boolean isExemptOrigin(JavaClass origin, String methodName) {
        if ("Pregeneration".equals(origin.getSimpleName()) || "Pregeneration".equals(topLevelSimpleName(origin))) {
            return true;
        }
        String top = topLevelFullName(origin);
        if ("dev.strategos.mod.server.match.MapImporter".equals(top)
                || "dev.strategos.mod.server.match.MapExporter".equals(top)) {
            return true;
        }
        return "dev.strategos.mod.server.world.BlockWriter".equals(topLevelFullName(origin))
                && "setBlock".equals(methodName);
    }

    private static String topLevelSimpleName(JavaClass c) {
        JavaClass current = c;
        while (current.getEnclosingClass().isPresent()) {
            current = current.getEnclosingClass().get();
        }
        return current.getSimpleName();
    }

    private static String topLevelFullName(JavaClass c) {
        JavaClass current = c;
        while (current.getEnclosingClass().isPresent()) {
            current = current.getEnclosingClass().get();
        }
        return current.getName();
    }

    @Test
    void chunkLoadsOnlyThroughTickets() {
        CHUNK_LOADS_ONLY_THROUGH_TICKETS.check(SHIPPED);
        assertBites(ChunkLoadFixtures.GetChunk.class);
        assertBites(ChunkLoadFixtures.GetChunkAt.class);
        assertBites(ChunkLoadFixtures.CacheGetChunk.class);
        assertBites(ChunkLoadFixtures.SetBlock.class);
        assertBites(ChunkLoadFixtures.GetBlockState.class);
        assertBites(ChunkLoadFixtures.GetBlockStateOfGetter.class);
        assertBites(ChunkLoadFixtures.GetFluidState.class);
        assertBites(ChunkLoadFixtures.GetBlockEntity.class);
        assertFalse(
                CHUNK_LOADS_ONLY_THROUGH_TICKETS
                        .evaluate(ArchClasses.fixtures(ChunkLoadFixtures.Pregeneration.class))
                        .hasViolation(),
                "Pregeneration simple name should be allowed");
    }

    private static void assertBites(Class<?> fixture) {
        assertTrue(
                CHUNK_LOADS_ONLY_THROUGH_TICKETS
                        .evaluate(ArchClasses.fixtures(fixture))
                        .hasViolation(),
                () -> "the rule no longer flags its fixture " + fixture.getName());
    }
}
