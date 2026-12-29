package me.rerere.rikkahub.data.sync

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.runtime.ModelAttemptFact
import me.rerere.rikkahub.data.runtime.ModelAttemptStatus
import me.rerere.rikkahub.data.runtime.ModelRoutingSnapshot
import me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus
import me.rerere.rikkahub.data.runtime.RuntimePersistedState
import me.rerere.rikkahub.data.runtime.RuntimeTaskExecution
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.InterruptedIOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class MigrationWriteFenceTest {
    @Test fun activeProviderOrWorkerCannotBeFrozenOrSilentlyCancelled() = runBlocking {
        val gate = MigrationAdmission()
        val activity = gate.enter()
        assertEquals("MIGRATION_WORK_STILL_ACTIVE", runCatching { gate.freeze() }.exceptionOrNull()?.message)
        activity.close()
        activity.close()
        gate.freeze().use { assertTrue(gate.capturing.value) }
        assertFalse(gate.capturing.value)
    }

    @Test fun racingTaskWaitsAndCancelDoesNotConsumeOrReplayIt() = runBlocking {
        val gate = MigrationAdmission()
        val freeze = gate.freeze()
        val started = AtomicBoolean()
        val cancelled = async(start = CoroutineStart.UNDISPATCHED) {
            gate.enter().use { fail("Cancelled task started after release") }
        }
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            gate.enter().use { started.set(true) }
        }
        assertFalse(started.get())
        assertFalse(pending.isCompleted)
        cancelled.cancelAndJoin()
        freeze.close()
        freeze.close()
        withTimeout(1000) { pending.await() }
        assertTrue(started.get())
        gate.freeze().close()
    }

    @Test fun cancelledHttpWaitNeverDispatchesAndGateRemainsReusable() {
        val gate = MigrationAdmission()
        val cancelled = AtomicBoolean(false)
        val arrived = CountDownLatch(1)
        val outcome = AtomicReference<Throwable?>()
        val freeze = gate.freeze()
        val waiter = Thread {
            arrived.countDown()
            outcome.set(runCatching { gate.enterHttp { cancelled.get() }.use { error("unexpected transmission") } }.exceptionOrNull())
        }
        waiter.start()
        try {
            assertTrue(arrived.await(2, TimeUnit.SECONDS))
            cancelled.set(true)
            waiter.join(2000)
            assertFalse(waiter.isAlive)
            assertTrue(outcome.get() is InterruptedIOException)
        } finally { freeze.close(); waiter.join(2000) }
        gate.enterHttp { false }.use { }
        gate.freeze().close()
    }

    @Test fun historicalRunningWaitingOrOrphanOperationsAreNotActivationAuthority() {
        val task = RuntimeTaskExecution("t", ModelOperation.CHAT, "s", RuntimeExecutionStatus.RUNNING,
            ModelRoutingSnapshot(ModelOperation.CHAT, 1, 1, emptyList(), 1), createdAt = 1, updatedAt = 2)
        val attempt = ModelAttemptFact("a", "t", "s", 0, providerId = "p", modelId = "m", modelName = "synthetic",
            status = ModelAttemptStatus.RUNNING, decisionReason = "synthetic", startedAt = 2)
        val state = RuntimePersistedState(
            tasks = listOf(task, task.copy(taskId = "done", status = RuntimeExecutionStatus.COMPLETED),
                task.copy(taskId = "wait", status = RuntimeExecutionStatus.WAITING_TOOL)),
            attempts = listOf(attempt, attempt.copy(id = "orphan", taskId = "lost")),
        )
        val dispositions = migrationDispositions(state).associateBy { it.taskId }
        assertTrue(dispositions.values.all { it.activation == "NEVER_REPLAY_FROM_MIGRATION" })
        assertTrue(dispositions.getValue("t").needsManualReconciliation)
        assertTrue(dispositions.getValue("wait").needsManualReconciliation)
        assertTrue(dispositions.getValue("lost").needsManualReconciliation)
        assertFalse(dispositions.getValue("done").needsManualReconciliation)
        assertEquals("MIGRATION_RUNTIME_DUPLICATE_ID",
            runCatching { migrationDispositions(state.copy(tasks = state.tasks + task)) }.exceptionOrNull()?.message)
    }

    @Test fun stagedBytesAreVerifiedAndUnmonitoredOrRacingFilesCannotBeCertified() = runBlocking {
        val directory = Files.createTempDirectory("migration-fence-test").toFile()
        try {
            val source = File(directory, "source").apply { writeText("synthetic state") }
            val privateStage = File(directory, "cache").apply { mkdir() }
            val target = File(privateStage, "staged")
            val bytes = source.readBytes()
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val changed = AtomicBoolean(false)
            val scope = MigrationWriteFence.Scope("synthetic", mapOf(source.canonicalPath to
                MigrationFileStamp(source.length(), hash, source.lastModified(), null)),
                privateStage, changed, MigrationActivityGate.editorEpoch())
            assertEquals(hash, scope.expectFile(source))
            scope.stageFile(source, target)
            assertArrayEquals(bytes, target.readBytes())
            assertEquals(1, scope.stagedFiles)
            target.writeText("corrupt")
            assertEquals("MIGRATION_STAGED_BYTES_CHANGED",
                runCatching { scope.verifyCopiedFile(source, target) }.exceptionOrNull()?.message)
            assertEquals("MIGRATION_UNMONITORED_SOURCE", runCatching {
                scope.expectFile(File(directory, "unknown"))
            }.exceptionOrNull()?.message)
            changed.set(true)
            assertEquals("MIGRATION_SOURCE_CHANGED", runCatching { scope.checkpoint() }.exceptionOrNull()?.message)
        } finally { directory.deleteRecursively() }
    }
}
