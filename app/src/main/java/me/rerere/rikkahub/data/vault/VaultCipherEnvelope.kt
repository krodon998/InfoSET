package me.rerere.rikkahub.data.vault

import kotlinx.serialization.json.*
import java.math.BigInteger
import java.security.KeyFactory
import java.security.spec.MGF1ParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/** Matches the Vault's existing RSA-OAEP-256 + AES-256-GCM archive format. */
internal fun sealVaultText(tag: String, text: String, publicKey: JsonObject): JsonObject {
    require(text.isNotBlank() && text.length <= 80_000)
    val jwk = publicKey.getValue("public_jwk").jsonObject
    check(jwk.getValue("kty").jsonPrimitive.content == "RSA")
    fun number(field: String) = BigInteger(1, Base64.getUrlDecoder().decode(jwk.getValue(field).jsonPrimitive.content))
    val rsa = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(number("n"), number("e")))
    val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    val gcm = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, aes) }
    gcm.updateAAD(tag.toByteArray(Charsets.UTF_8))
    val wrap = Cipher.getInstance("RSA/ECB/OAEPPadding").apply {
        init(Cipher.ENCRYPT_MODE, rsa, OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT))
    }
    val b64 = Base64.getUrlEncoder().withoutPadding()
    return buildJsonObject {
        put("version", 1)
        put("alg", "RSA-OAEP-256+A256GCM")
        put("key_version", publicKey.getValue("key_version").jsonPrimitive.int)
        put("aad", tag)
        put("iv", b64.encodeToString(gcm.iv))
        put("encrypted_key", b64.encodeToString(wrap.doFinal(aes.encoded)))
        put("ciphertext", b64.encodeToString(gcm.doFinal(text.toByteArray(Charsets.UTF_8))))
    }
}
