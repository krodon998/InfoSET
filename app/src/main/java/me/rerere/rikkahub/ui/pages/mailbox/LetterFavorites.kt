package me.rerere.rikkahub.ui.pages.mailbox

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.material3.IconButton
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass

/** A local bookmark never rewrites a delivered letter or keeps a second copy of its contents. */
internal object LetterFavorites {
    private fun store(context: Context) = context.getSharedPreferences("mail_local_favorites", Context.MODE_PRIVATE)
    private fun read(prefs: SharedPreferences) = prefs.all.mapNotNull { (id, value) ->
        (value as? Long)?.let { id to it }
    }.toMap()

    fun set(context: Context, id: String, favorite: Boolean): Boolean {
        if (id.isBlank() || (favorite && id in MailTrash.ids(context))) return false
        val prefs = store(context)
        if (prefs.contains(id) == favorite) return false
        if (favorite) prefs.edit().putLong(id, System.currentTimeMillis()).apply()
        else prefs.edit().remove(id).apply()
        return true
    }

    @Composable
    fun observe(): Map<String, Long> {
        val app = LocalContext.current.applicationContext
        val prefs = remember(app) { store(app) }
        var current by remember(prefs) { mutableStateOf(read(prefs)) }
        DisposableEffect(prefs) {
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { source, _ -> current = read(source) }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            current = read(prefs)
            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }
        return current
    }
}

internal data class LetterStar(val marked: Boolean, val click: () -> Unit) {
    val label get() = if (marked) "取消收藏" else "收藏"
}

@Composable
internal fun letterStar(id: String): LetterStar {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val marked = id in LetterFavorites.observe()
    return LetterStar(marked) {
        if (LetterFavorites.set(context, id, !marked)) {
            toaster.show(if (marked) "已取消收藏" else "已收藏信件")
        }
    }
}

@Composable
internal fun SentLetterStar(id: String) {
    val star = letterStar(id)
    IconButton(onClick = star.click, modifier = Modifier
        .hairlineGlass(CircleShape, Infoset.palette, tint = .80f, elevation = 4.dp)
        .semantics { contentDescription = star.label }) {
        GlyphIcon(Glyph.Star, if (star.marked) Infoset.palette.accent else Infoset.palette.ink2,
            size = 21.dp, filled = star.marked)
    }
}
