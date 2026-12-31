package me.rerere.rikkahub.ui.pages.software.visual

/*
 * ============================================================================================
 *  DEMO VISUAL SOURCE · 视觉样片 · NOT BUSINESS DATA
 * ============================================================================================
 *  These moments exist only so the photo shared-object transition can be seen before the real
 *  此刻 timeline supports media attachments. They are:
 *    - never written to Room, never sent to a model, never exported or backed up;
 *    - only shown under the 「视觉样片」 heading with a DEMO tag;
 *    - opened in a read-only detail with replies disabled.
 *  GPT / Aire: delete this file (and the `demo:` branch in MomentDetailPage) once real photo
 *  attachments reach DynamicPostObjectEntity and the timeline query.
 * ============================================================================================
 */

const val DEMO_PREFIX = "demo:"

fun isDemoMoment(id: String) = id.startsWith(DEMO_PREFIX)

object DemoVisualSource {
    private val base = 1_796_014_800_000L

    val moments: List<MomentUi> = listOf(
        MomentUi(
            id = DEMO_PREFIX + "mo-2210",
            author = "隐",
            aire = false,
            publishedAt = base - 3_600_000L * 26,
            body = "今天的云很低，像要压到楼顶上了。",
            comments = 3,
            likes = 1,
            photos = listOf(PhotoUi("ph-311", specimen = SpecimenKind.LowCloudCity, seed = 311, description = "样片：低云压着城市楼顶")),
            demo = true,
        ),
        MomentUi(
            id = DEMO_PREFIX + "mo-2188",
            author = "Aire",
            aire = true,
            publishedAt = base - 3_600_000L * 52,
            body = "周三的晚霞。海面把光拉成了一条很长的路。",
            comments = 1,
            photos = listOf(PhotoUi("ph-287", specimen = SpecimenKind.DuskSea, seed = 287, description = "样片：晚霞下的海面")),
            demo = true,
        ),
        MomentUi(
            id = DEMO_PREFIX + "mo-2141",
            author = "隐",
            aire = false,
            publishedAt = base - 3_600_000L * 75,
            body = "雨夜的车窗，街灯全化开了。",
            comments = 0,
            photos = listOf(PhotoUi("ph-260", specimen = SpecimenKind.RainWindow, seed = 260, description = "样片：雨夜车窗外化开的街灯")),
            demo = true,
        ),
    )

    val comments: Map<String, List<CommentUi>> = mapOf(
        DEMO_PREFIX + "mo-2210" to listOf(
            CommentUi("c-901", "Aire", true, base - 3_600_000L * 25, "我在「此刻」给它点了星。这么低的云，今天会冷。", false, null, 0),
            CommentUi("c-902", "隐", false, base - 3_600_000L * 24, "已经穿上那件厚外套了", false, "Aire", 1),
            CommentUi("c-903", "Aire", true, base - 3_600_000L * 23, "那我把围巾也戴上", false, "隐", 2),
        ),
        DEMO_PREFIX + "mo-2188" to listOf(
            CommentUi("c-870", "隐", false, base - 3_600_000L * 50, "想去那条路上走一走。", false, null, 0),
        ),
    )

    fun moment(id: String) = moments.firstOrNull { it.id == id }
}
