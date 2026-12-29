package me.rerere.rikkahub.data.sync

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Old side of the future new-app pairing. A ZIP password, imported file, arbitrary
 * certificate or caller-supplied public key is NOT a trusted destination. The only
 * production constructor uses exact-package Binder IPC to a separately installed
 * app signed by the same release signer, distinct UID and a fresh challenge.
 *
 * Phase 0 deliberately contains no receiver. The new app must implement the fixed
 * service, authenticate the old sender UID/package/signature and get migration
 * consent before registering the nonce and origin signing key. The new app must
 * generate its RSA key in its own AndroidKeyStore, non-exportable private key.
 */
internal class VerifiedMigrationMailRecipient private constructor(
    internal val key: PublicKey,
    internal val originSigning: KeyPair,
    private val nonce: ByteArray,
    private val pairedAt: Long,
    private val destinationUid: Int,
) {
    private val used = AtomicBoolean(false)

    internal fun claim(context: Context): MigrationMailSealCodec.Binding {
        require(SystemClock.elapsedRealtime() - pairedAt in 0..PAIRING_VALID_MS) { "Migration pairing expired" }
        checkTrusted(context)
        check(used.compareAndSet(false, true)) { "Migration pairing already used" }
        return MigrationMailSealCodec.Binding(
            OLD_PACKAGE, DESTINATION_PACKAGE, nonce.copyOf(),
            MigrationMailSealCodec.digest(key.encoded),
            MigrationMailSealCodec.digest(originSigning.public.encoded),
        )
    }

    internal fun checkTrusted(context: Context) {
        check(trustedUid(context) == destinationUid) { "Migration destination identity changed" }
    }

    companion object {
        const val OLD_PACKAGE = "com.infoset.app"
        const val DESTINATION_PACKAGE = "com.infoset.home"
        const val DESTINATION_SERVICE = "com.infoset.home.migration.MailSealPairingService"
        const val REQUEST = 0x53454101
        const val REPLY = 0x53454102
        const val PAIRING_VALID_MS = 10 * 60 * 1000L
        private const val NONCE = "migration_nonce"
        private const val ORIGIN_KEY = "origin_signing_key"
        private const val ORIGIN_DIGEST = "origin_signing_digest"
        private const val DESTINATION_KEY = "destination_rsa_key"
        private val service = ComponentName(DESTINATION_PACKAGE, DESTINATION_SERVICE)

        @Suppress("DEPRECATION")
        private fun trustedUid(context: Context): Int {
            check(context.packageName == OLD_PACKAGE) { "Wrong source app for mailbox migration" }
            val pm = context.packageManager
            check(pm.checkSignatures(OLD_PACKAGE, DESTINATION_PACKAGE) == PackageManager.SIGNATURE_MATCH) {
                "Migration destination is unavailable or has the wrong signer"
            }
            val app = pm.getApplicationInfo(DESTINATION_PACKAGE, 0)
            check(app.uid != context.applicationInfo.uid && pm.getPackagesForUid(app.uid)?.toSet() ==
                setOf(DESTINATION_PACKAGE)) { "Migration destination UID is not isolated" }
            val info = pm.getServiceInfo(service, 0)
            check(info.packageName == DESTINATION_PACKAGE && info.name == DESTINATION_SERVICE && info.exported &&
                info.applicationInfo.uid == app.uid && info.enabled && app.enabled) { "Wrong migration pairing service" }
            return app.uid
        }

        suspend fun pair(context: Context): VerifiedMigrationMailRecipient {
            val app = context.applicationContext
            val origin = withContext(Dispatchers.Default) {
                KeyPairGenerator.getInstance("EC").apply {
                    initialize(ECGenParameterSpec("secp256r1"))
                }.generateKeyPair()
            }
            return withContext(Dispatchers.Main) {
                val expectedUid = trustedUid(app)
                val nonce = ByteArray(32).also(SecureRandom()::nextBytes)
                val originDigest = MigrationMailSealCodec.digest(origin.public.encoded)
                val reply = CompletableDeferred<PublicKey>()
                val receiver = Messenger(Handler(Looper.getMainLooper()) { message ->
                    try {
                        check(message.what == REPLY && message.sendingUid == expectedUid && trustedUid(app) == expectedUid)
                        val data = message.data
                        val receivedNonce = requireNotNull(data.getByteArray(NONCE))
                        val receivedOrigin = requireNotNull(data.getByteArray(ORIGIN_DIGEST))
                        check(MessageDigest.isEqual(receivedNonce, nonce) && MessageDigest.isEqual(receivedOrigin, originDigest))
                        val encoded = requireNotNull(data.getByteArray(DESTINATION_KEY))
                        require(encoded.size in 1..2048)
                        val recipient = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(encoded))
                        MigrationMailSealCodec.validateRecipient(recipient)
                        reply.complete(recipient)
                    } catch (_: Exception) {
                        reply.completeExceptionally(IllegalStateException("Mailbox migration pairing proof rejected"))
                    }
                    true
                })
                val connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                        try {
                            check(name == service && trustedUid(app) == expectedUid)
                            Messenger(binder).send(Message.obtain(null, REQUEST).apply {
                                replyTo = receiver
                                data = Bundle().apply {
                                    putByteArray(NONCE, nonce)
                                    putByteArray(ORIGIN_KEY, origin.public.encoded)
                                }
                            })
                        } catch (_: Exception) {
                            reply.completeExceptionally(IllegalStateException("Mailbox migration pairing unavailable"))
                        }
                    }

                    override fun onServiceDisconnected(name: ComponentName) {
                        reply.completeExceptionally(IllegalStateException("Mailbox migration pairing disconnected"))
                    }

                    override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
                    override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
                }
                var bound = false
                try {
                    bound = app.bindService(Intent().setComponent(service), connection, Context.BIND_AUTO_CREATE)
                    check(bound) { "Migration destination is not ready" }
                    val destinationKey = withTimeout(60_000L) { reply.await() }
                    check(trustedUid(app) == expectedUid)
                    VerifiedMigrationMailRecipient(destinationKey, origin, nonce, SystemClock.elapsedRealtime(), expectedUid)
                } finally {
                    reply.cancel()
                    if (bound) app.unbindService(connection)
                }
            }
        }
    }
}
