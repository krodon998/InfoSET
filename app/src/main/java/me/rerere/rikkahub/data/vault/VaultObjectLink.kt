package me.rerere.rikkahub.data.vault

import android.content.Context
import java.util.UUID

// A room object keeps its target across process death. Its reference conveys no read grant.
internal class VaultObjectLink(context: Context) {
    private val prefs = context.getSharedPreferences("habitat_object_links", Context.MODE_PRIVATE)

    fun resolve(): PrivateVaultRef? = prefs.getString("private_vault", null)?.let {
        runCatching { PrivateVaultRef(UUID.fromString(it)) }.getOrNull()
    }

    fun bind(ref: PrivateVaultRef) {
        prefs.edit().putString("private_vault", ref.id.toString()).apply()
    }
}
