package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.CrossAppOperationEntity
import me.rerere.rikkahub.data.db.entity.CrossAppConfirmationEntity
import me.rerere.rikkahub.data.db.entity.HomeMaintenanceIncidentEntity
import me.rerere.rikkahub.data.repository.CrossAppConfirmationStatuses
import me.rerere.rikkahub.data.repository.CrossAppOperationPolicy
import me.rerere.rikkahub.data.repository.CrossAppOperationRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel

class CrossAppOperationVM(
    private val repository: CrossAppOperationRepository,
) : ViewModel() {
    val operations = repository.observeOperations().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )
    val incidents = repository.observeIncidents().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )
    val confirmations = repository.observeConfirmations().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    private val deciding = mutableStateMapOf<String, Boolean>()
    private val failed = mutableStateMapOf<String, Boolean>()

    fun isDeciding(operationId: String) = deciding.containsKey(operationId)
    fun decisionFailed(operationId: String) = failed.containsKey(operationId)

    fun decide(operationId: String, stepKey: String, approved: Boolean) {
        if (deciding.put(operationId, true) == true) return
        failed.remove(operationId)
        viewModelScope.launch {
            try {
                repository.decideConfirmation(
                    operationId = operationId,
                    stepKey = stepKey,
                    approved = approved,
                    requestingActorId = INFOSET_USER_ACTOR_ID,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed[operationId] = true
            } finally {
                deciding.remove(operationId)
            }
        }
    }
}

@Composable
fun CrossAppOperationPage(vm: CrossAppOperationVM = koinViewModel()) {
    val operations by vm.operations.collectAsStateWithLifecycle()
    val incidents by vm.incidents.collectAsStateWithLifecycle()
    val confirmations by vm.confirmations.collectAsStateWithLifecycle()
    val incidentByOperation = incidents.associateBy(HomeMaintenanceIncidentEntity::operationId)
    val pendingByOperation = confirmations
        .filter { it.status == CrossAppConfirmationStatuses.PENDING }
        .groupBy { it.operationId }
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.cross_app_operation_page_title)) },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("description") {
                Text(
                    stringResource(R.string.cross_app_operation_page_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (operations.isEmpty()) {
                item("empty") { Text(stringResource(R.string.cross_app_operation_empty)) }
            } else {
                items(operations, key = CrossAppOperationEntity::id) { operation ->
                    OperationCard(
                        operation = operation,
                        pendingConfirmations = pendingByOperation[operation.id].orEmpty(),
                        incident = incidentByOperation[operation.id],
                        deciding = vm.isDeciding(operation.id),
                        decisionFailed = vm.decisionFailed(operation.id),
                        onDecision = { stepKey, approved -> vm.decide(operation.id, stepKey, approved) },
                    )
                }
            }
        }
    }
}

@Composable
private fun OperationCard(
    operation: CrossAppOperationEntity,
    pendingConfirmations: List<CrossAppConfirmationEntity>,
    incident: HomeMaintenanceIncidentEntity?,
    deciding: Boolean,
    decisionFailed: Boolean,
    onDecision: (String, Boolean) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(operation.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        operation.actionKey,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AssistChip(onClick = {}, label = { Text(operation.status) })
            }
            Text(
                stringResource(
                    R.string.cross_app_operation_attempts,
                    operation.attemptCount,
                    operation.maxAttempts,
                ),
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                "${operation.originAppId} · ${operation.riskLevel}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            operation.failureReason?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                )
            }
            if (decisionFailed) Text(stringResource(R.string.cross_app_operation_decision_failed),
                color = MaterialTheme.colorScheme.error)
            pendingConfirmations.forEach { confirmation ->
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val irreversibleStage = when {
                            confirmation.stepKey.endsWith(CrossAppOperationPolicy.IRREVERSIBLE_CONFIRM_FIRST_SUFFIX) -> "第 1/2 次确认"
                            confirmation.stepKey.endsWith(CrossAppOperationPolicy.IRREVERSIBLE_CONFIRM_SECOND_SUFFIX) -> "第 2/2 次确认"
                            else -> null
                        }
                        Text(
                            buildString {
                                append(
                                    stringResource(
                                        R.string.cross_app_operation_confirmation,
                                        confirmation.targetAppId,
                                        confirmation.riskLevel,
                                    )
                                )
                                irreversibleStage?.let { append(" · $it") }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(enabled = !deciding, onClick = { onDecision(confirmation.stepKey, false) }) {
                                Text(stringResource(R.string.cross_app_operation_deny))
                            }
                            Button(enabled = !deciding, onClick = { onDecision(confirmation.stepKey, true) }) {
                                Text(stringResource(R.string.cross_app_operation_approve))
                            }
                        }
                    }
                }
            }
            if (incident != null) {
                val repairQueueLabel = stringResource(R.string.cross_app_operation_in_repair_queue)
                Text(
                    buildString {
                        append(repairQueueLabel)
                        append(" · ${incident.status}")
                        incident.diagnosticStatus?.let { append(" · $it") }
                        append(" · recovery ${incident.recoveryAttemptCount}/1")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                incident.diagnosticReason?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
            }
        }
    }
}
