package com.example.newsapp.ui

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.newsapp.MainActivity
import com.example.newsapp.data.NewsItem
import com.example.newsapp.data.NotificationHistoryEntry
import com.example.newsapp.data.NotificationRule
import com.example.newsapp.data.SettingsRepository
import java.time.LocalTime

suspend fun showNewsAlert(context: Context, settings: SettingsRepository, rule: NotificationRule, items: List<NewsItem>) {
    if (rule.includeKeywords.isEmpty()) return
    val hour = LocalTime.now().hour
    val quiet = if (rule.quietStartHour <= rule.quietEndHour) {
        hour in rule.quietStartHour until rule.quietEndHour
    } else hour >= rule.quietStartHour || hour < rule.quietEndHour
    if (quiet) return
    val match = items.firstNotNullOfOrNull { item ->
        val text = item.title + " " + item.description
        val included = rule.includeKeywords.filter { text.contains(it, ignoreCase = true) }
        val source = rule.sourceKeywords.firstOrNull { (item.sourceName + item.sourceUrl).contains(it, true) }
        if (included.isEmpty() || rule.excludeKeywords.any { text.contains(it, true) } ||
            (rule.sourceKeywords.isNotEmpty() && source == null)) null
        else NotificationHistoryEntry(item.id, item, System.currentTimeMillis(), included, source)
    } ?: return
    settings.saveNotification(match)
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel("news_updates", "关键词新闻", NotificationManager.IMPORTANCE_DEFAULT))
    val link = Intent(context, MainActivity::class.java).putExtra("target_news_id", match.item.id)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val intent = PendingIntent.getActivity(context, 1, link, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    manager.notify(1, NotificationCompat.Builder(context, "news_updates")
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle(match.item.title)
        .setContentText(match.item.sourceName + " · " + match.matchedKeywords.joinToString("、"))
        .setAutoCancel(true).setContentIntent(intent).build())
}
