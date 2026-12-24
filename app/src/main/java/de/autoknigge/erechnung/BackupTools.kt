package de.autoknigge.erechnung

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import java.io.File
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Das Sicherungs-Passwort liegt nur verschlüsselt im Android-Schlüsselspeicher (Keystore) des Handys. */
object Vault {
    private const val ALIAS = "erechnung_sicherung"
    private const val PREFS = "sicherung"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()
        )
        return g.generateKey()
    }

    fun has(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("pw")

    fun put(ctx: Context, pw: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(pw.toByteArray(Charsets.UTF_8))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("pw", Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)).apply()
    }

    fun get(ctx: Context): String? = try {
        val s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("pw", null)
        if (s == null) null else {
            val p = s.split(":")
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)))
            String(c.doFinal(Base64.decode(p[1], Base64.NO_WRAP)), Charsets.UTF_8)
        }
    } catch (e: Exception) { null }
}

/** Erzeugt und liest die verschlüsselte Sicherungsdatei (alles in einer Datei). */
object BackupFile {
    const val EXT = ".erbackup"

    fun create(ctx: Context, d: Data, password: String): ByteArray {
        val files = linkedMapOf<String, ByteArray>()
        files["daten.json"] = Store.toJson(d).toByteArray(Charsets.UTF_8)
        files["info.txt"] = ("E-Rechnung Sicherung\nVersion ${BuildConfig.VERSION_NAME}\nErstellt ${System.currentTimeMillis()}").toByteArray()
        Logo.bytes(ctx)?.let { files["logo.jpg"] = it }
        Store.archiveDir(ctx).listFiles()?.filter { it.isFile }?.forEach { files["archiv/" + it.name] = it.readBytes() }
        return BackupCrypto.encrypt(BackupCrypto.pack(files), password.toCharArray())
    }

    /** null = erfolgreich, sonst die Fehlermeldung. Die bisherigen Daten bleiben als Kopie im App-Speicher. */
    fun restore(ctx: Context, blob: ByteArray, password: String): String? {
        if (!BackupCrypto.isBackup(blob)) return "Das ist keine Sicherungsdatei dieser App."
        val plain = BackupCrypto.decrypt(blob, password.toCharArray()) ?: return "Passwort falsch oder Datei beschädigt."
        val files = try { BackupCrypto.unpack(plain) } catch (e: Exception) { return "Die Sicherung ist beschädigt." }
        val d = files["daten.json"]?.let { Store.fromJson(String(it, Charsets.UTF_8)) } ?: return "In der Sicherung fehlen die Daten."
        try {
            val cur = File(ctx.filesDir, "daten.json")
            if (cur.exists()) cur.copyTo(File(ctx.filesDir, "daten-vor-wiederherstellung.json"), true)
            files["logo.jpg"]?.let { Logo.putBytes(ctx, it) }
            for ((name, bytes) in files) {
                if (!name.startsWith("archiv/")) continue
                val n = name.removePrefix("archiv/")
                if (n.isBlank() || n.contains('/') || n.contains("..")) continue
                File(Store.archiveDir(ctx), n).writeBytes(bytes)
            }
            Store.save(ctx, d)
        } catch (e: Exception) { return "Wiederherstellen fehlgeschlagen: ${e.message}" }
        return null
    }
}

/** Tägliche Erinnerung: „Sicherung senden?“, aber nur, wenn sich seit der letzten Sicherung etwas geändert hat. */
object BackupReminder {
    const val CHANNEL = "sicherung"
    private const val WORK = "sicherung_erinnerung_zeit"

    /** Uhrzeit der täglichen Erinnerung (Standard 18:00) */
    fun hour(ctx: Context) = ctx.getSharedPreferences("sicherung", Context.MODE_PRIVATE).getInt("remind_h", 18)
    fun minute(ctx: Context) = ctx.getSharedPreferences("sicherung", Context.MODE_PRIVATE).getInt("remind_m", 0)
    fun setTime(ctx: Context, h: Int, m: Int) { ctx.getSharedPreferences("sicherung", Context.MODE_PRIVATE).edit().putInt("remind_h", h).putInt("remind_m", m).apply() }

    private fun delayToNext(h: Int, m: Int): Long {
        val now = java.util.Calendar.getInstance()
        val t = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, h); set(java.util.Calendar.MINUTE, m); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }
        if (!t.after(now)) t.add(java.util.Calendar.DAY_OF_MONTH, 1)
        return t.timeInMillis - now.timeInMillis
    }

    /** Plant die nächste Erinnerung zur gewählten Uhrzeit (Android kann sie um einige Minuten verschieben). */
    fun schedule(ctx: Context, on: Boolean, fromWorker: Boolean = false) {
        val wm = WorkManager.getInstance(ctx)
        wm.cancelUniqueWork("sicherung_erinnerung")
        if (!on) { wm.cancelUniqueWork(WORK); return }
        val req = OneTimeWorkRequestBuilder<BackupReminderWorker>().setInitialDelay(delayToNext(hour(ctx), minute(ctx)), TimeUnit.MILLISECONDS).build()
        wm.enqueueUniqueWork(WORK, if (fromWorker) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, req)
    }
}

class BackupReminderWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    override fun doWork(): Result {
        val ctx = applicationContext
        val prefs = ctx.getSharedPreferences("sicherung", Context.MODE_PRIVATE)
        val backupOn = prefs.getBoolean("remind", false) && Vault.has(ctx)
        val offersOn = prefs.getBoolean("offer_remind", true)
        val overdueOn = prefs.getBoolean("overdue_remind", true)
        if (!backupOn && !offersOn && !overdueOn) return Result.success()
        BackupReminder.schedule(ctx, true, true)
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.success()
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(BackupReminder.CHANNEL, "Erinnerungen", NotificationManager.IMPORTANCE_DEFAULT))
        fun notify(id: Int, title: String, text: String, extra: String?) {
            val i = Intent(ctx, MainActivity::class.java).apply {
                if (extra != null) putExtra(extra, true); addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pi = PendingIntent.getActivity(ctx, id, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(ctx, BackupReminder.CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(text)
                .setContentIntent(pi).setAutoCancel(true).build()
            try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (e: SecurityException) {}
        }
        val f = File(ctx.filesDir, "daten.json")
        if (backupOn && f.exists() && f.lastModified() > prefs.getLong("last", 0L))
            notify(7, "Sicherung senden?", "Seit der letzten Sicherung hat sich etwas geändert. Tippen zum Senden.", "sicherung")
        if (overdueOn) {
            val td = java.time.LocalDate.now().toString()
            val due = Store.load(ctx).invoices.count { reminderDue(it, td) }
            val lastN = prefs.getString("overdue_notified", "") ?: ""
            if (due > 0 && (lastN.isBlank() || daysBetween(lastN, td) >= 2)) {
                notify(9, "Mahnung fällig", if (due == 1) "Eine Rechnung ist überfällig. Zahlungserinnerung oder Mahnung erstellen?" else "$due Rechnungen sind überfällig. Zahlungserinnerung oder Mahnung erstellen?", null)
                prefs.edit().putString("overdue_notified", td).apply()
            }
        }
        if (offersOn) {
            val td = java.time.LocalDate.now().toString()
            val waiting = Store.load(ctx).invoices.count { offerWaiting(it, td) }
            val lastN = prefs.getString("offer_notified", "") ?: ""
            if (waiting > 0 && (lastN.isBlank() || daysBetween(lastN, td) >= 2)) {
                notify(8, "Angebot wartet auf Unterschrift", if (waiting == 1) "Ein Angebot ist noch nicht unterschrieben zurück. Beim Kunden nachfragen?" else "$waiting Angebote sind noch nicht unterschrieben zurück. Beim Kunden nachfragen?", null)
                prefs.edit().putString("offer_notified", td).apply()
            }
        }
        return Result.success()
    }
}
