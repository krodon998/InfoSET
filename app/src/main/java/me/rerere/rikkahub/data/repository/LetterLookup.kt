package me.rerere.rikkahub.data.repository

/** Keyset pagination is stable across newer imports and ties in millisecond timestamps. */
internal data class LetterLookup(
    val before: Long = Long.MAX_VALUE,
    val after: String = "",
    val checked: Int = 0,
    val phase: String = "searching",
) {
    fun encode() = "$before|$after|$checked|$phase"

    companion object {
        const val PAGE = 8
        fun decode(value: String?): LetterLookup {
            if (value == null) return LetterLookup()
            val fields = value.split('|')
            require(fields.size == 4)
            return LetterLookup(fields[0].toLong(), fields[1], fields[2].toInt(), fields[3])
        }
    }
}
