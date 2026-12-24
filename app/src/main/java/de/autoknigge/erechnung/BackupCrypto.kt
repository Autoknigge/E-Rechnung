package de.autoknigge.erechnung

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Reiner Kotlin-Kern der verschlüsselten Sicherung (ohne Android-Klassen).
 * Aufbau der Datei: "ERBK" + Version (1 Byte) + Salt (16) + IV (12) + AES-256-GCM-Chiffrat.
 * Der Schlüssel entsteht aus dem Passwort mit PBKDF2-HMAC-SHA256 (200.000 Runden).
 */
object BackupCrypto {
    private val MAGIC = byteArrayOf('E'.code.toByte(), 'R'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), 1)
    private const val ITER = 200_000

    private fun key(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITER, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(raw, "AES")
    }

    fun isBackup(b: ByteArray): Boolean = b.size > MAGIC.size + 28 && MAGIC.indices.all { b[it] == MAGIC[it] }

    fun encrypt(plain: ByteArray, password: CharArray): ByteArray {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        c.updateAAD(MAGIC)
        return MAGIC + salt + iv + c.doFinal(plain)
    }

    /** null, wenn das Passwort falsch ist oder die Datei verändert/beschädigt wurde. */
    fun decrypt(blob: ByteArray, password: CharArray): ByteArray? {
        if (!isBackup(blob)) return null
        return try {
            val salt = blob.copyOfRange(MAGIC.size, MAGIC.size + 16)
            val iv = blob.copyOfRange(MAGIC.size + 16, MAGIC.size + 28)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
            c.updateAAD(MAGIC)
            c.doFinal(blob, MAGIC.size + 28, blob.size - MAGIC.size - 28)
        } catch (e: Exception) { null }
    }

    fun pack(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, bytes) in files) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
        }
        return out.toByteArray()
    }

    fun unpack(bytes: ByteArray): Map<String, ByteArray> {
        val m = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory) m[e.name] = z.readBytes()
            }
        }
        return m
    }
}
