package me.rerere.rikkahub.ui.pages.software

import android.app.DatePickerDialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.ObservationSurface
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.koin.compose.koinInject

private data class ProjectedMemoryStar(
    val atom: MemoryAtom,
    val center: Offset,
    val radius: Float,
    val depth: Float,
    val galaxyId: String? = null,
    val colorKey: String? = null,
)

private data class GalaxyWorldPoint(
    val x: Float,
    val y: Float,
    val z: Float,
)

@Composable
internal fun MemoryStarMap(
    memoryId: String,
    atoms: List<MemoryAtom>,
    modifier: Modifier = Modifier,
    onOpenMarkdownSource: (String) -> Unit = {},
    onOpenChatSource: (conversationId: String, messageId: String?) -> Unit = { _, _ -> },
    onUpdateAtom: (MemoryAtom) -> Unit = {},
    onDeleteAtom: (MemoryAtom) -> Unit = {},
) {
    SoftwareVisualHost {
        ObservationSurface {
        val p = Infoset.palette
        val t = Infoset.type
        val galaxyRepository = koinInject<MemoryGalaxyRepository>()
        val galaxies by remember(galaxyRepository, memoryId) {
            galaxyRepository.observe(memoryId)
        }.collectAsStateWithLifecycle(initialValue = emptyList())
        var yaw by rememberSaveable { mutableFloatStateOf(-0.34f) }
        var pitch by rememberSaveable { mutableFloatStateOf(0.18f) }
        var zoom by rememberSaveable { mutableFloatStateOf(1f) }
        var widthPx by remember { mutableIntStateOf(0) }
        var heightPx by remember { mutableIntStateOf(0) }
        var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
        var selectedGalaxy by rememberSaveable { mutableStateOf<String?>(null) }
        var editingId by remember { mutableStateOf<String?>(null) }
        var editTopic by remember { mutableStateOf("") }
        var editStatement by remember { mutableStateOf("") }
        var editDate by remember { mutableStateOf<LocalDate?>(null) }
        val context = LocalContext.current
        val zone = remember { ZoneId.systemDefault() }

        val projected = remember(atoms, galaxies, widthPx, heightPx, yaw, pitch, zoom) {
            if (widthPx <= 0 || heightPx <= 0) {
                emptyList()
            } else if (galaxies.isEmpty()) {
                val ordered = atoms.sortedWith(
                    compareBy<MemoryAtom> { memoryVisualTime(it) }
                        .thenBy { it.id }
                )
                val firstTime = ordered.firstOrNull()?.let(::memoryVisualTime) ?: 0L
                val lastTime = ordered.lastOrNull()?.let(::memoryVisualTime) ?: firstTime
                val coreId = ordered.firstOrNull()?.id
                ordered.mapIndexed { index, atom ->
                    projectMemoryAtom(
                        atom = atom,
                        index = index,
                        count = ordered.size,
                        firstTime = firstTime,
                        lastTime = lastTime,
                        coreId = coreId,
                        origin = GalaxyWorldPoint(0f, 0f, 0f),
                        localScale = 1f,
                        galaxyId = null,
                        colorKey = null,
                        width = widthPx.toFloat(),
                        height = heightPx.toFloat(),
                        yaw = yaw,
                        pitch = pitch,
                        zoom = zoom,
                    )
                }.sortedBy { it.depth }
            } else {
                val atomsById = atoms.associateBy { it.id }
                val stableGalaxies = galaxies.sortedWith(
                    compareBy<me.rerere.rikkahub.data.repository.MemoryGalaxy> { it.createdAt }
                        .thenBy { it.id }
                )
                val assignedIds = stableGalaxies.flatMapTo(hashSetOf()) { it.atomIds }
                buildList {
                    stableGalaxies.forEachIndexed { galaxyIndex, galaxy ->
                        val members = galaxy.atomIds
                            .mapNotNull(atomsById::get)
                            .sortedWith(compareBy<MemoryAtom> { memoryVisualTime(it) }.thenBy { it.id })
                        if (members.isEmpty()) return@forEachIndexed

                        val firstTime = memoryVisualTime(members.first())
                        val lastTime = memoryVisualTime(members.last())
                        val origin = galaxyWorldCenter(galaxy.id, galaxyIndex, stableGalaxies.size)
                        val localScale = galaxyLocalScale(stableGalaxies.size)
                        members.forEachIndexed { index, atom ->
                            add(
                                projectMemoryAtom(
                                    atom = atom,
                                    index = index,
                                    count = members.size,
                                    firstTime = firstTime,
                                    lastTime = lastTime,
                                    coreId = members.first().id,
                                    origin = origin,
                                    localScale = localScale,
                                    galaxyId = galaxy.id,
                                    colorKey = galaxy.colorKey,
                                    width = widthPx.toFloat(),
                                    height = heightPx.toFloat(),
                                    yaw = yaw,
                                    pitch = pitch,
                                    zoom = zoom,
                                )
                            )
                        }
                    }

                    atoms
                        .filter { it.id !in assignedIds }
                        .sortedWith(compareBy<MemoryAtom> { memoryVisualTime(it) }.thenBy { it.id })
                        .forEachIndexed { index, atom ->
                            add(
                                projectUnassignedAtom(
                                    atom = atom,
                                    index = index,
                                    count = atoms.count { it.id !in assignedIds },
                                    width = widthPx.toFloat(),
                                    height = heightPx.toFloat(),
                                    yaw = yaw,
                                    pitch = pitch,
                                    zoom = zoom,
                                )
                            )
                        }
                }.sortedBy { it.depth }
            }
        }
        val selected = remember(atoms, selectedId) { atoms.firstOrNull { it.id == selectedId } }
        val focusStar = projected.firstOrNull { it.atom.id == selectedId && it.galaxyId == selectedGalaxy }
        val center = Offset(widthPx / 2f, heightPx / 2f)
        val focusScale = if (focusStar == null) 1f else 1.18f
        val focusDuration = if (Infoset.env.reducedMotion) 0 else 200
        val scale by animateFloatAsState(focusScale, tween(focusDuration), label = "memory focus scale")
        val pan by animateOffsetAsState(
            focusStar?.let { (center - it.center) * focusScale } ?: Offset.Zero,
            tween(focusDuration), label = "memory focus position",
        )
        val editing = remember(atoms, editingId) { atoms.firstOrNull { it.id == editingId } }

        editing?.let { atom ->
            AlertDialog(
                onDismissRequest = { editingId = null },
                containerColor = p.paper,
                title = { IText("编辑记忆星", t.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = editTopic,
                            onValueChange = { editTopic = it },
                            label = { IText("标题 / 主题", t.bodySmall) },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = editStatement,
                            onValueChange = { editStatement = it },
                            label = { IText("正文", t.bodySmall) },
                            minLines = 3,
                            maxLines = 7,
                        )
                        QuietAction(
                            editDate?.let { "发生日期 · $it" } ?: "发生日期 · 未知",
                            {
                                val seed = editDate ?: LocalDate.now(zone)
                                DatePickerDialog(
                                    context,
                                    { _, year, month, day ->
                                        editDate = LocalDate.of(year, month + 1, day)
                                    },
                                    seed.year,
                                    seed.monthValue - 1,
                                    seed.dayOfMonth,
                                ).show()
                            },
                        )
                        if (editDate != null) {
                            QuietAction("清除日期", { editDate = null })
                        }
                    }
                },
                confirmButton = {
                    QuietAction(
                        "保存",
                        {
                            val statement = editStatement.trim()
                            if (statement.isNotEmpty()) {
                                onUpdateAtom(
                                    atom.copy(
                                        statement = statement,
                                        topic = editTopic.trim().takeIf { it.isNotEmpty() },
                                        occurredAt = editDate
                                            ?.atStartOfDay(zone)
                                            ?.toInstant()
                                            ?.toEpochMilli(),
                                    )
                                )
                                editingId = null
                            }
                        },
                        enabled = editStatement.isNotBlank(),
                    )
                },
                dismissButton = {
                    QuietAction("取消", { editingId = null })
                },
            )
        }

        Column(
            modifier = modifier
                .background(p.paper)
                .padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MemoryGalaxyHeader(
                memoryId = memoryId,
                atoms = atoms,
            )
            Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                IText("原子星图", t.section)
                Mono(if (atoms.isEmpty()) "NO MEMORY ATOMS" else "${atoms.size} REAL ATOMS · DRAG ROTATE · PINCH ZOOM", micro = true)
                IText(
                    if (atoms.isEmpty()) "这里还没有真实原子记忆。"
                    else if (galaxies.isEmpty()) {
                        "还没有建立星系：真实记忆暂时沿一条时间银河展开。建立 Galaxy 后，同一原子可在多个星系拥有视觉投影，未归类的继续作为游离星。"
                    } else {
                        "全局星图按真实 Galaxy 分组；每个星系内部仍按时间从核心向外生长，多归属不复制 MemoryAtom，游离星也不会被强行分类。"
                    },
                    t.bodySmall,
                )
            }

            if (atoms.isNotEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(310.dp)
                        .clipToBounds()
                        .onSizeChanged {
                            widthPx = it.width
                            heightPx = it.height
                        }
                        .semantics {
                            contentDescription = "真实原子记忆星图，共${atoms.size}颗星。拖动旋转，双指缩放，点星查看原文。"
                        }
                        .pointerInput(atoms) {
                            detectTransformGestures { _, pan, gestureZoom, rotation ->
                                yaw += pan.x / 360f + rotation * (PI.toFloat() / 180f) * .35f
                                pitch = (pitch + pan.y / 420f).coerceIn(-1.15f, 1.15f)
                                zoom = (zoom * gestureZoom).coerceIn(.58f, 2.4f)
                            }
                        }
                        .pointerInput(projected) {
                            detectTapGestures { point ->
                                val chartPoint = center + (point - center - pan) / scale
                                val hit = projected
                                    .asReversed()
                                    .filter { star -> (star.center - chartPoint).getDistance() <= maxOf(18f, star.radius * 2.2f) }
                                    .minByOrNull { star -> (star.center - chartPoint).getDistance() }
                                selectedGalaxy = hit?.galaxyId
                                selectedId = hit?.atom?.id
                            }
                        }
                ) {
                    Canvas(Modifier.matchParentSize().graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = pan.x
                        translationY = pan.y
                    }) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(p.accent.copy(alpha = .08f), p.accent.copy(alpha = 0f)),
                                center = center,
                                radius = min(size.width, size.height) * .46f,
                            ),
                            radius = min(size.width, size.height) * .46f,
                            center = center,
                        )
                        for (ring in listOf(.26f, .48f, .70f, .92f)) {
                            var previous: Offset? = null
                            for (step in 0..64) {
                                val angle = (step / 64f) * (PI.toFloat() * 2f)
                                val point = projectGalaxyPoint(
                                    x = cos(angle) * ring,
                                    y = 0f,
                                    z = sin(angle) * ring,
                                    width = size.width,
                                    height = size.height,
                                    yaw = yaw,
                                    pitch = pitch,
                                    zoom = zoom,
                                ).first
                                previous?.let {
                                    drawLine(
                                        color = p.gold.copy(alpha = .055f),
                                        start = it,
                                        end = point,
                                        strokeWidth = 1.dp.toPx(),
                                    )
                                }
                                previous = point
                            }
                        }

                        if (galaxies.isNotEmpty()) {
                            val stableGalaxies = galaxies.sortedWith(
                                compareBy<me.rerere.rikkahub.data.repository.MemoryGalaxy> { it.createdAt }
                                    .thenBy { it.id }
                            )
                            stableGalaxies.forEachIndexed { index, galaxy ->
                                val origin = galaxyWorldCenter(galaxy.id, index, stableGalaxies.size)
                                val galaxyCenter = projectGalaxyPoint(
                                    x = origin.x,
                                    y = origin.y,
                                    z = origin.z,
                                    width = size.width,
                                    height = size.height,
                                    yaw = yaw,
                                    pitch = pitch,
                                    zoom = zoom,
                                ).first
                                val color = galaxyColor(galaxy.colorKey, galaxy.id)
                                val haloRadius = min(size.width, size.height) *
                                    if (stableGalaxies.size == 1) .30f else .13f
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        listOf(
                                            color.copy(alpha = .11f),
                                            color.copy(alpha = .025f),
                                            color.copy(alpha = 0f),
                                        ),
                                        center = galaxyCenter,
                                        radius = haloRadius,
                                    ),
                                    center = galaxyCenter,
                                    radius = haloRadius,
                                )
                                drawCircle(color.copy(alpha = .18f), 3.dp.toPx(), galaxyCenter)
                            }
                        }

                        val byGroup = projected.groupBy { it.galaxyId }.mapValues { (_, stars) ->
                            stars.associateBy { it.atom.id }
                        }
                        val drawnRelations = HashSet<String>()
                        for (star in projected) {
                            val sameGroup = byGroup[star.galaxyId].orEmpty()
                            for (relationId in star.atom.relations) {
                                val target = sameGroup[relationId] ?: continue
                                val pair = if (star.atom.id < target.atom.id) {
                                    star.atom.id + "\u001f" + target.atom.id
                                } else {
                                    target.atom.id + "\u001f" + star.atom.id
                                }
                                val key = (star.galaxyId ?: "FREE") + "\u001f" + pair
                                if (drawnRelations.add(key)) {
                                    val relationColor = if (star.galaxyId == null) {
                                        p.line2
                                    } else {
                                        galaxyColor(star.colorKey, star.galaxyId)
                                    }
                                    drawLine(
                                        color = relationColor.copy(alpha = .20f),
                                        start = star.center,
                                        end = target.center,
                                        strokeWidth = 1.dp.toPx(),
                                    )
                                }
                            }
                        }

                        projected.forEach { star ->
                            val selectedStar = star.atom.id == selectedId
                            val activity = (
                                ln(1.0 + star.atom.recallCount + star.atom.surfaceCount) /
                                    ln(10.0)
                                ).toFloat().coerceIn(0f, 1.5f)
                            val activation = star.atom.activation.toFloat().coerceIn(0f, 1f)
                            val importance = (star.atom.importance ?: .5).toFloat().coerceIn(0f, 1f)
                            val alpha = (
                                .18f + activation * .38f + activity * .10f + importance * .20f
                                ).coerceIn(.20f, .94f)
                            val color = if (star.atom.pinned || selectedStar) {
                                p.gold
                            } else if (star.galaxyId != null) {
                                galaxyColor(star.colorKey, star.galaxyId)
                            } else {
                                p.accent
                            }
                            val halo = star.radius * if (selectedStar) 3.8f else 2.7f
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(color.copy(alpha = if (selectedStar) .34f else .16f), color.copy(alpha = 0f)),
                                    center = star.center,
                                    radius = halo,
                                ),
                                radius = halo,
                                center = star.center,
                            )
                            drawCircle(color.copy(alpha = alpha), star.radius, star.center)
                            if (selectedStar) {
                                drawCircle(
                                    color = p.gold.copy(alpha = .78f),
                                    radius = star.radius + 5.dp.toPx(),
                                    center = star.center,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = selected != null,
                enter = fadeIn(tween(if (Infoset.env.reducedMotion) 0 else 140, delayMillis = focusDuration)),
                exit = fadeOut(tween(0)),
            ) {
                selected?.let { atom ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(p.sheet)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Mono(atom.topic?.takeIf { it.isNotBlank() } ?: "UNASSIGNED ATOM", color = if (atom.pinned) p.gold else p.accent)
                        IText(atom.statement, t.body)
                        QuietAction("返回星图", { selectedId = null })
                        val counters = "浮现 ${atom.surfaceCount} · 主动召回 ${atom.recallCount} · 激活 ${"%.2f".format(atom.activation)}"
                        Mono(counters, micro = true)
                        atom.importance?.let { importance ->
                            Mono("重要性 ${"%.2f".format(importance.coerceIn(0.0, 1.0))}", micro = true)
                        }
                        atom.occurredAt?.let { occurred ->
                            Mono(
                                "发生于 " + Instant.ofEpochMilli(occurred).atZone(zone).toLocalDate().toString(),
                                micro = true,
                            )
                        } ?: Mono("发生时间未知", micro = true)
                        atom.sourceSummary?.takeIf { it.isNotBlank() }?.let { source ->
                            IText("来源 · $source", t.bodySmall)
                        }
                        atom.sourceExcerpt?.takeIf { it.isNotBlank() && it != atom.statement }?.let { excerpt ->
                            IText(excerpt, t.bodySmall, maxLines = 3)
                        }
                        atom.sourceRef
                            ?.takeIf { atom.sourceKind == "MARKDOWN" && it.isNotBlank() }
                            ?.let { sourcePath ->
                                QuietAction("打开来源", { onOpenMarkdownSource(sourcePath) })
                            }
                        atom.sourceRef
                            ?.takeIf {
                                atom.sourceKind == "CHAT" &&
                                    atom.state != MemoryAtomState.TOMBSTONED &&
                                    it.isNotBlank()
                            }
                            ?.let { source ->
                                val conversationId = source.substringBefore('#')
                                val messageId = source.substringAfter('#', "").takeIf(String::isNotBlank)
                                QuietAction("回到来源消息", { onOpenChatSource(conversationId, messageId) })
                            }
                        if (atom.state != MemoryAtomState.TOMBSTONED) {
                            MemoryGalaxyMembershipEditor(
                                memoryId = memoryId,
                                atom = atom,
                            )
                        }
                        if (atom.sourceKind != "MARKDOWN" && atom.state != MemoryAtomState.TOMBSTONED) {
                            QuietAction(
                                "编辑星星",
                                {
                                    editingId = atom.id
                                    editTopic = atom.topic.orEmpty()
                                    editStatement = atom.statement
                                    editDate = atom.occurredAt
                                        ?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
                                },
                            )
                            QuietAction(
                                "删除星星",
                                {
                                    onDeleteAtom(atom)
                                    selectedId = null
                                },
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

private fun projectMemoryAtom(
    atom: MemoryAtom,
    index: Int,
    count: Int,
    firstTime: Long,
    lastTime: Long,
    coreId: String?,
    origin: GalaxyWorldPoint,
    localScale: Float,
    galaxyId: String?,
    colorKey: String?,
    width: Float,
    height: Float,
    yaw: Float,
    pitch: Float,
    zoom: Float,
): ProjectedMemoryStar {
    if (atom.id == coreId) {
        val (center, depthScale) = projectGalaxyPoint(
            x = origin.x,
            y = origin.y,
            z = origin.z,
            width = width,
            height = height,
            yaw = yaw,
            pitch = pitch,
            zoom = zoom,
        )
        return ProjectedMemoryStar(
            atom = atom,
            center = center,
            radius = memoryStarRadius(atom, depthScale, core = true) * starLocalRadiusScale(localScale),
            depth = rotatedDepth(origin.x, origin.y, origin.z, yaw, pitch),
            galaxyId = galaxyId,
            colorKey = colorKey,
        )
    }

    val atomTime = memoryVisualTime(atom)
    val timeProgress = if (lastTime > firstTime) {
        ((atomTime - firstTime).toDouble() / (lastTime - firstTime).toDouble()).toFloat().coerceIn(0f, 1f)
    } else {
        if (count <= 1) 0f else index.toFloat() / (count - 1).toFloat()
    }

    val radial = .08f + timeProgress.toDouble().pow(.85).toFloat() * .90f
    val branch = (index and 1) * PI.toFloat()
    val spin = radial * 5.35f
    val jitterKey = galaxyId?.let { "$it\u001f${atom.id}" } ?: atom.id
    val angleJitter = hashSigned(jitterKey, 0x13C6EF37) * .24f
    val radialJitter = hashSigned(jitterKey, 0x4A39B70D) * (.025f + radial * .07f)
    val r = (radial + radialJitter).coerceIn(.04f, 1f)
    val angle = branch + spin + angleJitter
    val localX = cos(angle) * r
    val localZ = sin(angle) * r
    val localY = hashSigned(jitterKey, 0x5F356495) * (.018f + r * .045f)
    val x = origin.x + localX * localScale
    val y = origin.y + localY * localScale
    val z = origin.z + localZ * localScale

    val (center, depthScale) = projectGalaxyPoint(
        x = x,
        y = y,
        z = z,
        width = width,
        height = height,
        yaw = yaw,
        pitch = pitch,
        zoom = zoom,
    )
    return ProjectedMemoryStar(
        atom = atom,
        center = center,
        radius = memoryStarRadius(atom, depthScale, core = false) * starLocalRadiusScale(localScale),
        depth = rotatedDepth(x, y, z, yaw, pitch),
        galaxyId = galaxyId,
        colorKey = colorKey,
    )
}

private fun projectUnassignedAtom(
    atom: MemoryAtom,
    index: Int,
    count: Int,
    width: Float,
    height: Float,
    yaw: Float,
    pitch: Float,
    zoom: Float,
): ProjectedMemoryStar {
    val base = if (count <= 1) 0f else index.toFloat() / count.toFloat()
    val angle = base * PI.toFloat() * 2f + hashSigned(atom.id, 0x24A9B55D) * .20f
    val r = .94f + hashSigned(atom.id, 0x6D5A56A9) * .07f
    val x = cos(angle) * r
    val z = sin(angle) * r
    val y = hashSigned(atom.id, 0x37F4A7C1) * .16f
    val (center, depthScale) = projectGalaxyPoint(
        x = x,
        y = y,
        z = z,
        width = width,
        height = height,
        yaw = yaw,
        pitch = pitch,
        zoom = zoom,
    )
    return ProjectedMemoryStar(
        atom = atom,
        center = center,
        radius = memoryStarRadius(atom, depthScale, core = false) * .82f,
        depth = rotatedDepth(x, y, z, yaw, pitch),
        galaxyId = null,
        colorKey = null,
    )
}

private fun galaxyWorldCenter(galaxyId: String, index: Int, count: Int): GalaxyWorldPoint {
    if (count <= 1) return GalaxyWorldPoint(0f, 0f, 0f)
    val angle = index.toFloat() / count.toFloat() * PI.toFloat() * 2f - PI.toFloat() / 2f
    val ring = when {
        count <= 3 -> .48f
        count <= 5 -> .57f
        else -> .63f
    }
    return GalaxyWorldPoint(
        x = cos(angle) * ring,
        y = hashSigned(galaxyId, 0x66A4C217) * .08f,
        z = sin(angle) * ring,
    )
}

private fun galaxyLocalScale(count: Int): Float = when {
    count <= 1 -> .82f
    count == 2 -> .47f
    count <= 4 -> .34f
    else -> .27f
}

private fun starLocalRadiusScale(localScale: Float): Float =
    (.76f + localScale * .28f).coerceIn(.78f, 1f)

private fun galaxyColor(colorKey: String?, fallbackKey: String): Color {
    val named = colorKey?.trim()?.lowercase()
    return when (named) {
        "gold", "amber", "金" -> Color(0xFFC8AE6A)
        "ice", "cyan", "冰" -> Color(0xFF75B6D7)
        "violet", "purple", "紫" -> Color(0xFFB0A7D5)
        "silver", "银" -> Color(0xFFA5B8E8)
        "blue", "cobalt", "蓝" -> Color(0xFF6F9CFF)
        else -> {
            val palette = listOf(
                Color(0xFF6F9CFF),
                Color(0xFF75B6D7),
                Color(0xFFA5B8E8),
                Color(0xFFC8AE6A),
                Color(0xFF7FA4C4),
                Color(0xFFB0A7D5),
            )
            palette[(colorKey ?: fallbackKey).hashCode().ushr(1) % palette.size]
        }
    }
}

private fun projectGalaxyPoint(
    x: Float,
    y: Float,
    z: Float,
    width: Float,
    height: Float,
    yaw: Float,
    pitch: Float,
    zoom: Float,
): Pair<Offset, Float> {
    val cy = cos(yaw)
    val sy = sin(yaw)
    val x1 = x * cy + z * sy
    val z1 = -x * sy + z * cy

    val cp = cos(pitch)
    val sp = sin(pitch)
    val y1 = y * cp - z1 * sp
    val z2 = y * sp + z1 * cp

    val perspective = 2.75f
    val depthScale = perspective / (perspective - z2)
    val screenScale = min(width, height) * .43f * zoom * depthScale
    return Offset(
        x = width / 2f + x1 * screenScale,
        y = height / 2f + y1 * screenScale,
    ) to depthScale
}

private fun rotatedDepth(x: Float, y: Float, z: Float, yaw: Float, pitch: Float): Float {
    val cy = cos(yaw)
    val sy = sin(yaw)
    val z1 = -x * sy + z * cy
    return y * sin(pitch) + z1 * cos(pitch)
}

private fun memoryStarRadius(atom: MemoryAtom, depthScale: Float, core: Boolean): Float {
    val activity = (
        ln(1.0 + atom.recallCount + atom.surfaceCount) /
            ln(10.0)
        ).toFloat().coerceIn(0f, 1.6f)
    val importance = (atom.importance ?: .5).toFloat().coerceIn(0f, 1f)
    val tierBonus = when {
        core -> 2.4f
        atom.pinned || importance >= .90f -> 1.8f
        importance >= .70f -> .9f
        else -> 0f
    }
    return (
        1.8f +
            atom.activation.toFloat().coerceIn(0f, 1f) * 2.1f +
            importance * 2.5f +
            activity * .95f +
            tierBonus
        ) * depthScale.coerceIn(.72f, 1.38f)
}

private fun memoryVisualTime(atom: MemoryAtom): Long =
    atom.occurredAt ?: atom.importedAt ?: atom.createdAt

private fun hashSigned(value: String, salt: Int): Float = hash01(value, salt) * 2f - 1f

private fun hash01(value: String, salt: Int): Float {
    var x = value.hashCode() xor salt
    x = x xor (x ushr 16)
    x *= -0x7a143595
    x = x xor (x ushr 13)
    x *= -0x3d4d51cb
    x = x xor (x ushr 16)
    return (x ushr 1).toFloat() / Int.MAX_VALUE.toFloat()
}
