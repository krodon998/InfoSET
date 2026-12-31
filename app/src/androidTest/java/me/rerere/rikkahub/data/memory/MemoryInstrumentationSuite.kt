package me.rerere.rikkahub.data.memory

import me.rerere.rikkahub.data.db.dao.CrossAppOperationDAOTest
import me.rerere.rikkahub.data.db.dao.DaddyHomeDAOTest
import me.rerere.rikkahub.data.db.dao.DynamicPostDAOTest
import me.rerere.rikkahub.data.db.dao.MemoryAtomDAOTest
import me.rerere.rikkahub.data.db.dao.MemoryGalaxyDAOTest
import me.rerere.rikkahub.data.db.dao.NavigationOriginDAOTest
import me.rerere.rikkahub.data.db.dao.ObjectReferenceDAOTest
import me.rerere.rikkahub.data.db.dao.RecoveryScheduleDAOTest
import me.rerere.rikkahub.data.db.dao.SharedStateDAOTest
import me.rerere.rikkahub.data.db.migrations.Migration_34_37_Test
import me.rerere.rikkahub.data.db.migrations.Migration_38_39_Test
import me.rerere.rikkahub.data.db.migrations.Migration_39_40_Test
import me.rerere.rikkahub.data.db.migrations.Migration_40_41_Test
import me.rerere.rikkahub.data.db.migrations.Migration_41_42_Test
import me.rerere.rikkahub.data.db.migrations.Migration_42_43_Test
import me.rerere.rikkahub.data.db.migrations.Migration_43_44_Test
import me.rerere.rikkahub.data.db.migrations.Migration_44_45_Test
import me.rerere.rikkahub.data.db.migrations.Migration_45_46_Test
import me.rerere.rikkahub.data.db.migrations.Migration_46_47_Test
import me.rerere.rikkahub.data.sync.BackupManagerTest
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveActionsTest
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealthTest
import org.junit.runner.RunWith
import org.junit.runners.Suite

@RunWith(Suite::class)
@Suite.SuiteClasses(
    me.rerere.rikkahub.data.repository.V85GroupedAtomMergeRoomTest::class,
    me.rerere.rikkahub.data.repository.V85ReviewWorkerLoopbackTest::class,
    me.rerere.rikkahub.data.db.fts.MessageFtsManagerTest::class,
    me.rerere.rikkahub.data.db.dao.MessageTimelinePageTest::class,
    MemoryAtomDAOTest::class,
    MemoryGalaxyDAOTest::class,
    me.rerere.rikkahub.data.db.dao.MemoryGalaxyV53DAOTest::class,
    GalaxyRecallInvarianceTest::class,
    me.rerere.rikkahub.data.repository.MemoryRecallP4Test::class,
    me.rerere.rikkahub.data.repository.TombstonePurgeRoomTest::class,
    me.rerere.rikkahub.ui.pages.memory.MemoryRecallInspectorComposeTest::class,
    me.rerere.rikkahub.ui.software.MemoryUniverseP8ComposeTest::class,
    me.rerere.rikkahub.ui.software.MemoryUniverseP9DetailTest::class,
    me.rerere.rikkahub.ui.software.MemoryUniverseP9EditComposeTest::class,
    me.rerere.rikkahub.ui.software.MemoryUniverseP10ArchiveComposeTest::class,
    me.rerere.rikkahub.ui.software.MemoryUniverseP10LargeDataTest::class,
    me.rerere.rikkahub.ui.software.MemoryUniverseP11GovernanceComposeTest::class,
    me.rerere.rikkahub.ui.software.MemoryUniverseP11ManageComposeTest::class,
    me.rerere.rikkahub.ui.software.MemoryUniverseP11ReviewComposeTest::class,
    me.rerere.rikkahub.ui.software.MemoryUniverseP11SettingsComposeTest::class,
    me.rerere.rikkahub.ui.software.MemoryUniverseP12ComposeTest::class,
    me.rerere.rikkahub.ui.software.MemoryUniverseP12VisualTest::class,
    ArchiveActionsTest::class,
    MemoryAtomEditServiceTest::class,
    MemoryGalaxyServiceTest::class,
    MemoryUniverseP5Test::class,
    MemoryUniverseP6Test::class,
    MemoryUniverseFixturesTest::class,
    SkyRenderHealthTest::class,
    SharedStateDAOTest::class,
    DynamicPostDAOTest::class,
    ObjectReferenceDAOTest::class,
    CrossAppOperationDAOTest::class,
    NavigationOriginDAOTest::class,
    RecoveryScheduleDAOTest::class,
    DaddyHomeDAOTest::class,
    me.rerere.rikkahub.data.vault.ProtectedReaderSurfaceTest::class,
    me.rerere.rikkahub.data.vault.VaultActorSessionTest::class,
    me.rerere.rikkahub.data.runtime.RuntimeFactStoreSchemaTest::class,
    Migration_34_37_Test::class,
    Migration_38_39_Test::class,
    Migration_39_40_Test::class,
    Migration_40_41_Test::class,
    Migration_41_42_Test::class,
    Migration_42_43_Test::class,
    Migration_43_44_Test::class,
    Migration_44_45_Test::class,
    Migration_45_46_Test::class,
    Migration_46_47_Test::class,
    me.rerere.rikkahub.data.db.migrations.Migration_47_48_Test::class,
    me.rerere.rikkahub.data.db.migrations.Migration_50_51_Test::class,
    me.rerere.rikkahub.data.db.migrations.Migration_51_52_Test::class,
    me.rerere.rikkahub.data.db.migrations.Migration_52_53_Test::class,
    me.rerere.rikkahub.data.sync.MemoryV53RestoreTest::class,
    me.rerere.rikkahub.data.db.PreMigrationBackupTest::class,
    BackupManagerTest::class,
)
class MemoryDataInstrumentationSuite

@RunWith(Suite::class)
@Suite.SuiteClasses(
    MemoryDataInstrumentationSuite::class,
    me.rerere.rikkahub.ui.software.SoftwareMomentJourneyTest::class,
)
class MemoryInstrumentationSuite
