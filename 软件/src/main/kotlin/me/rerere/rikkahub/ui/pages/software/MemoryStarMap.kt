package me.rerere.rikkahub.ui.pages.software

import android.app.DatePickerDialog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.matchParentSize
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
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

private data class ProjectedMemoryStar(
    val atom: MemoryAtom,
    val center: Offset,
    val radius: Float,
    val depth: Float,
)

@Composable
internal fun MemoryStarMap(
    atoms: List<MemoryAtom>,
    modifier: Modifier = Modifier,
    onOpenMarkdownSource: (String) -> Unit = {},
    onUpdateAtom: (MemoryAtom) -> Unit = {},
) {
    SoftwareVisualHost {
        val p = Infoset.palette
        val t = Infoset.type
        var yaw by rememberSaveable { mutableFloatStateOf(-0.34f) }
        var pitch by rememberSaveable { mutableFloatStateOf(0.18f) }
        var zoom by rememberSaveable { mutableFloatStateOf(1f) }
        var widthPx by remember { mutableIntStateOf(0) }
        var heightPx by remember { mutableIntStateOf(0) }
        var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
        var editingId by remember { mutableStateOf<String?>(null) }
        var editTopic by remember { mutableStateOf("") }
        var editStatement by remember { mutableStateOf("") }
        var editDate by remember { mutableStateOf<LocalDate?>(null) }
        val context = LocalContext.current
        val zone = remember { ZoneId.systemDefault() }

        val projected = remember(atoms, widthPx, heightPx, yaw, pitch, zoom) {
            if (widthPx <= 0 || heightPx <= 0) emptyList()
            else atoms.map { atom ->
                projectMemoryAtom(atom, widthPx.toFloat(), heightPx.toFloat(), yaw, pitch, zoom)
            }.sortedBy { it.depth }
        }
        val selected = remember(atoms, selectedId) { atoms.firstOrNull { it.id == selectedId } }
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
            Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                IText("原子星图", t.section)
                Mono(if (atoms.isEmpty()) "NO MEMORY ATOMS" else "${atoms.size} REAL ATOMS · DRAG ROTATE · PINCH ZOOM", micro = true)
                IText(
                    if (atoms.isEmpty()) "这里还没有真实原子记忆。"
                    else "每颗星都对应同一记忆库里的真实 MemoryAtom；亮度与大小来自激活、浮现和主动召回记录。",
                    t.bodySmall,
                )
            }

            if (atoms.isNotEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(310.dp)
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
                                selectedId = projected
                                    .asReversed()
                                    .filter { star -> (star.center - point).getDistance() <= maxOf(18f, star.radius * 2.2f) }
                                    .minByOrNull { star -> (star.center - point).getDistance() }
                                    ?.atom
                                    ?.id
                            }
                        }
                ) {
                    Canvas(Modifier.matchParentSize()) {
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
                        drawCircle(
                            color = p.lineFaint,
                            radius = min(size.width, size.height) * .34f,
                            center = center,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                        )
                        drawCircle(
                            color = p.lineFaint,
                            radius = min(size.width, size.height) * .21f,
                            center = center,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                        )

                        val byId = projected.associateBy { it.atom.id }
                        val drawnRelations = HashSet<String>()
                        for (star in projected) {
                            for (relationId in star.atom.relations) {
                                val target = byId[relationId] ?: continue
                                val key = if (star.atom.id < target.atom.id) {
                                    star.atom.id + "\u001f" + target.atom.id
                                } else {
                                    target.atom.id + "\u001f" + star.atom.id
                                }
                                if (drawnRelations.add(key)) {
                                    drawLine(
                                        color = p.line2.copy(alpha = .20f),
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
                            val color = if (star.atom.pinned || selectedStar) p.gold else p.accent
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
                    val counters = "浮现 ${atom.surfaceCount} · 主动召回 ${atom.recallCount} · 激活 ${"%.2f".format(atom.activation)}"
                    Mono(counters, micro = true)
                    atom.importance?.let { importance ->
                        Mono("重要性 ${"%.2f".format(importance.coerceIn(0.0, 1.0))}", micro = true)
                    }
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
                    if (atom.sourceKind != "MARKDOWN") {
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
                    }
                }
            }
        }
    }
}

private fun projectMemoryAtom(
    atom: MemoryAtom,
    width: Float,
    height: Float,
    yaw: Float,
    pitch: Float,
    zoom: Float,
): ProjectedMemoryStar {
    val a = hash01(atom.id, 0x13579BDF)
    val b = hash01(atom.id, 0x2468ACE)
    val c = hash01(atom.id, 0x51ED270B)
    val theta = (2.0 * PI * a).toFloat()
    val vertical = (b * 2f - 1f).coerceIn(-1f, 1f)
    val radial = sqrt((1f - vertical * vertical).coerceAtLeast(0f))
    val shell = .22f + .78f * c.toDouble().pow(.58).toFloat()

    val x = cos(theta) * radial * shell
    val y = vertical * shell
    val z = sin(theta) * radial * shell

    val cy = cos(yaw)
    val sy = sin(yaw)
    val x1 = x * cy + z * sy
    val z1 = -x * sy + z * cy

    val cp = cos(pitch)
    val sp = sin(pitch)
    val y1 = y * cp - z1 * sp
    val z2 = y * sp + z1 * cp

    val perspective = 2.7f
    val depthScale = perspective / (perspective - z2)
    val screenScale = min(width, height) * .38f * zoom * depthScale
    val center = Offset(
        x = width / 2f + x1 * screenScale,
        y = height / 2f + y1 * screenScale,
    )
    val activity = (
        ln(1.0 + atom.recallCount + atom.surfaceCount) /
            ln(10.0)
        ).toFloat().coerceIn(0f, 1.6f)
    val importance = (atom.importance ?: .5).toFloat().coerceIn(0f, 1f)
    val radius = (
        1.7f +
            atom.activation.toFloat().coerceIn(0f, 1f) * 2.8f +
            importance * 2.2f +
            activity * 1.05f +
            if (atom.pinned) 1.1f else 0f
        ) * depthScale.coerceIn(.68f, 1.42f)

    return ProjectedMemoryStar(atom, center, radius, z2)
}

private fun hash01(value: String, salt: Int): Float {
    var x = value.hashCode() xor salt
    x = x xor (x ushr 16)
    x *= -0x7a143595
    x = x xor (x ushr 13)
    x *= -0x3d4d51cb
    x = x xor (x ushr 16)
    return (x ushr 1).toFloat() / Int.MAX_VALUE.toFloat()
}
