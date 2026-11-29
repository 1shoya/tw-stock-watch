package io.github.oneshoya.twstockwatch.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.oneshoya.twstockwatch.MainActivity
import io.github.oneshoya.twstockwatch.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

object Notifier {
    private const val CH_ALARM = "alarm_v1"
    private const val CH_INFO = "info_v1"

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val alarm = NotificationChannel(CH_ALARM, "買賣提醒（鈴聲）", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
            )
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 400)
        }
        val info = NotificationChannel(CH_INFO, "情報與一般通知", NotificationManager.IMPORTANCE_DEFAULT)
        nm.createNotificationChannel(alarm)
        nm.createNotificationChannel(info)
    }

    /** loud = true 用鬧鐘鈴聲（可在設定改成一般通知音），並視設定語音播報 */
    suspend fun notify(ctx: Context, id: Int, title: String, text: String, loud: Boolean) {
        ensureChannels(ctx)
        val useAlarm = loud && Prefs.bool(ctx, "alarm_sound", true)
        val intent = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, if (useAlarm) CH_ALARM else CH_INFO)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(intent)
            .setAutoCancel(true)
            .setPriority(if (loud) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .build()
        val canPost = Build.VERSION.SDK_INT < 33 ||
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (canPost) NotificationManagerCompat.from(ctx).notify(id, n)
        if (loud && Prefs.bool(ctx, "voice", true)) speak(ctx, title)
    }

    suspend fun speak(ctx: Context, text: String) {
        var tts: TextToSpeech? = null
        val ok = withTimeoutOrNull(8000) {
            suspendCancellableCoroutine<Boolean> { cont ->
                tts = TextToSpeech(ctx.applicationContext) { status -> if (cont.isActive) cont.resume(status == TextToSpeech.SUCCESS) }
            }
        } ?: false
        val t = tts ?: return
        try {
            if (ok) {
                t.language = Locale.TAIWAN
                val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                t.setAudioAttributes(attrs)
                t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tsw")
                delay(600L + text.length * 250L)
            }
        } finally {
            t.shutdown()
        }
    }
}
