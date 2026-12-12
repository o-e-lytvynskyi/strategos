package dev.strategos.gametest;

import dev.strategos.gametest.suites.AbilityTests;
import dev.strategos.gametest.suites.AiSoak;
import dev.strategos.gametest.suites.AiTests;
import dev.strategos.gametest.suites.ArenaTests;
import dev.strategos.gametest.suites.AvoidTests;
import dev.strategos.gametest.suites.BodyTests;
import dev.strategos.gametest.suites.BuildTests;
import dev.strategos.gametest.suites.BuildingTests;
import dev.strategos.gametest.suites.CameraTests;
import dev.strategos.gametest.suites.CaptureTests;
import dev.strategos.gametest.suites.CatapultTests;
import dev.strategos.gametest.suites.CivTests;
import dev.strategos.gametest.suites.CombatTests;
import dev.strategos.gametest.suites.CommandTests;
import dev.strategos.gametest.suites.CommanderBoundsTests;
import dev.strategos.gametest.suites.CommanderPairingTests;
import dev.strategos.gametest.suites.CommanderPowerTests;
import dev.strategos.gametest.suites.ConstructionTests;
import dev.strategos.gametest.suites.ContentTests;
import dev.strategos.gametest.suites.CoopAuthorityTransportTests;
import dev.strategos.gametest.suites.CoopReplicationTests;
import dev.strategos.gametest.suites.CorralTests;
import dev.strategos.gametest.suites.CountdownTests;
import dev.strategos.gametest.suites.DebugTests;
import dev.strategos.gametest.suites.DecayTests;
import dev.strategos.gametest.suites.EcoTests;
import dev.strategos.gametest.suites.ExpiryPolicyTests;
import dev.strategos.gametest.suites.FaultTests;
import dev.strategos.gametest.suites.FidelityTests;
import dev.strategos.gametest.suites.FirstPersonTests;
import dev.strategos.gametest.suites.FishingTests;
import dev.strategos.gametest.suites.FogTests;
import dev.strategos.gametest.suites.FormationTests;
import dev.strategos.gametest.suites.GarrisonTests;
import dev.strategos.gametest.suites.HealTests;
import dev.strategos.gametest.suites.HeroTests;
import dev.strategos.gametest.suites.IngressAuditTests;
import dev.strategos.gametest.suites.IngressCorpusTests;
import dev.strategos.gametest.suites.IngressDecodeTests;
import dev.strategos.gametest.suites.IngressIdentityTests;
import dev.strategos.gametest.suites.IngressOriginTests;
import dev.strategos.gametest.suites.IngressRateTests;
import dev.strategos.gametest.suites.IngressTypeRateTests;
import dev.strategos.gametest.suites.JournalTests;
import dev.strategos.gametest.suites.LobbyAdmissionTests;
import dev.strategos.gametest.suites.LobbyNetworkTests;
import dev.strategos.gametest.suites.LobbyPreparationTests;
import dev.strategos.gametest.suites.LootTests;
import dev.strategos.gametest.suites.MapAuthoringTests;
import dev.strategos.gametest.suites.MapImportLightTests;
import dev.strategos.gametest.suites.MapSeedSmokeTests;
import dev.strategos.gametest.suites.MapTests;
import dev.strategos.gametest.suites.MatchEpochTests;
import dev.strategos.gametest.suites.MatchTests;
import dev.strategos.gametest.suites.MultiplayerKitTests;
import dev.strategos.gametest.suites.NavTests;
import dev.strategos.gametest.suites.NavalPathTests;
import dev.strategos.gametest.suites.NetTests;
import dev.strategos.gametest.suites.OrderTests;
import dev.strategos.gametest.suites.PacingTests;
import dev.strategos.gametest.suites.PathTests;
import dev.strategos.gametest.suites.PerfTests;
import dev.strategos.gametest.suites.PersistenceTests;
import dev.strategos.gametest.suites.PhaseTests;
import dev.strategos.gametest.suites.ProdTests;
import dev.strategos.gametest.suites.ProtectionTests;
import dev.strategos.gametest.suites.RecipientAccessTests;
import dev.strategos.gametest.suites.RecipientFxTests;
import dev.strategos.gametest.suites.RecipientQueueTests;
import dev.strategos.gametest.suites.RecipientRejoinTests;
import dev.strategos.gametest.suites.RecipientTransferTests;
import dev.strategos.gametest.suites.ReconnectLifecycleTests;
import dev.strategos.gametest.suites.ReconnectRestoreTests;
import dev.strategos.gametest.suites.RelicTests;
import dev.strategos.gametest.suites.ReplicationTests;
import dev.strategos.gametest.suites.RetryNoReasonSelfTest;
import dev.strategos.gametest.suites.SacredSiteTests;
import dev.strategos.gametest.suites.ScenarioTests;
import dev.strategos.gametest.suites.SelfTests;
import dev.strategos.gametest.suites.SharedBatchSelfTest;
import dev.strategos.gametest.suites.SharedVisionTests;
import dev.strategos.gametest.suites.SkirmishTests;
import dev.strategos.gametest.suites.StoneWallTests;
import dev.strategos.gametest.suites.TeamPingTests;
import dev.strategos.gametest.suites.TechTests;
import dev.strategos.gametest.suites.TerritoryTests;
import dev.strategos.gametest.suites.TicketLeakSelfTest;
import dev.strategos.gametest.suites.TowerTests;
import dev.strategos.gametest.suites.TradeTests;
import dev.strategos.gametest.suites.TransportTests;
import dev.strategos.gametest.suites.TutorialTests;
import dev.strategos.gametest.suites.WallTests;
import dev.strategos.gametest.suites.WriterTests;
import java.util.List;

/** The suites one GameTest run holds; gametest code, so static lists are fine here. */
public final class Suites {
    private Suites() {}

    static List<Class<?>> forRun(boolean perf, String selftest) {
        if (perf) {
            return List.of(PerfTests.class);
        }
        return switch (selftest) {
            case "retry" -> List.of(SelfTests.class);
            case "retryNoReason" -> List.of(RetryNoReasonSelfTest.class);
            case "sharedBatch" -> List.of(SharedBatchSelfTest.class);
            case "ticketLeak" -> List.of(TicketLeakSelfTest.class);
            default ->
                List.of(
                        AbilityTests.class,
                        AiFoundationTests.class,
                        AiSoak.class,
                        AiTests.class,
                        AreaClaimTests.class,
                        ArenaTests.class,
                        AvoidTests.class,
                        BuildTests.class,
                        BuildingTests.class,
                        BodyTests.class,
                        CameraTests.class,
                        CaptureTests.class,
                        CatapultTests.class,
                        CoexistenceTests.class,
                        CommanderPowerTests.class,
                        CommanderBoundsTests.class,
                        CommanderPairingTests.class,
                        ReplicationTests.class,
                        ScenarioTests.class,
                        CivTests.class,
                        CombatTests.class,
                        DecayTests.class,
                        FirstPersonTests.class,
                        FollowTicketTests.class,
                        FormationTests.class,
                        GarrisonTests.class,
                        HealTests.class,
                        HeroTests.class,
                        LootTests.class,
                        MatchTests.class,
                        CommandTests.class,
                        ContentTests.class,
                        ConstructionTests.class,
                        CorralTests.class,
                        TradeTests.class,
                        CountdownTests.class,
                        RelicTests.class,
                        SacredSiteTests.class,
                        SharedVisionTests.class,
                        TerritoryTests.class,
                        TowerTests.class,
                        ProdTests.class,
                        DebugTests.class,
                        EcoTests.class,
                        PersistenceTests.class,
                        FaultTests.class,
                        FogTests.class,
                        FidelityTests.class,
                        JournalTests.class,
                        MapAuthoringTests.class,
                        MapImportLightTests.class,
                        MapTests.class,
                        MaterialiseOnceTests.class,
                        OpenWorldMarchTests.class,
                        MapSeedSmokeTests.class,
                        TutorialTests.class,
                        NavTests.class,
                        NavalPathTests.class,
                        FishingTests.class,
                        TransportTests.class,
                        NetTests.class,
                        MultiplayerKitTests.class,
                        CoopReplicationTests.class,
                        IngressIdentityTests.class,
                        IngressOriginTests.class,
                        IngressRateTests.class,
                        IngressTypeRateTests.class,
                        TeamPingTests.class,
                        IngressDecodeTests.class,
                        IngressAuditTests.class,
                        IngressCorpusTests.class,
                        RecipientAccessTests.class,
                        RecipientFxTests.class,
                        RecipientQueueTests.class,
                        RecipientRejoinTests.class,
                        MatchEpochTests.class,
                        ReconnectLifecycleTests.class,
                        ReconnectRestoreTests.class,
                        ExpiryPolicyTests.class,
                        RecipientTransferTests.class,
                        CoopAuthorityTransportTests.class,
                        OrderTests.class,
                        NoChunkLoadTests.class,
                        PathTests.class,
                        PhaseTests.class,
                        PacingTests.class,
                        ProtectionTests.class,
                        SkirmishTests.class,
                        StoneWallTests.class,
                        LobbyAdmissionTests.class,
                        LobbyPreparationTests.class,
                        LobbyNetworkTests.class,
                        TechTests.class,
                        WallTests.class,
                        WriterTests.class);
        };
    }
}
