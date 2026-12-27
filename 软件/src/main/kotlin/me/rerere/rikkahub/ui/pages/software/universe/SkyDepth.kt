package me.rerere.rikkahub.ui.pages.software.universe

/** Most frames only move adjacent silhouettes past one another. Keep stable
 * ties and reuse the previous ordering instead of allocating pairs or lists. */
internal class SkyDepth(count: Int) {
    private val indices = IntArray(count) { it }

    fun backToFront(depth: FloatArray): IntArray {
        for (i in 1 until indices.size) {
            val id = indices[i]
            var j = i
            while (j > 0 && depth[indices[j - 1]] > depth[id]) {
                indices[j] = indices[j - 1]
                j--
            }
            indices[j] = id
        }
        return indices
    }
}
