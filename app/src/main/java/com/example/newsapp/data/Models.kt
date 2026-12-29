package com.example.newsapp.data

import kotlinx.serialization.Serializable

@Serializable
data class CrashReport(
    val id: String,
    val timestamp: Long,
    val threadName: String,
    val exceptionClass: String,
    val message: String = "",
    val stacktrace: String = ""
)

@Serializable
data class AppBackup(
    val rssSources: List<RssSource> = emptyList(),
    val aiConfig: AiConfig = AiConfig(),
    val notificationRule: NotificationRule = NotificationRule(),
    val readingPrefs: ReadingPrefs = ReadingPrefs(),
    val aiTopicSubscriptions: List<AiTopicSubscription> = emptyList(),
    val readLaterIds: Set<String> = emptySet(),
    val historicalSourceUrls: Set<String> = emptySet()
)

@Serializable
data class SyncAccountConfig(
    val endpointUrl: String = "",
    val username: String = "",
    val password: String = "",
    val deviceName: String = "",
    val autoSync: Boolean = false,
    val lastSyncAt: Long = 0L
)

@Serializable
data class SyncSnapshot(
    val rssSources: List<RssSource> = emptyList(),
    val historyEntries: List<HistoryEntry> = emptyList(),
    val readNewsIds: Set<String> = emptySet(),
    val favoriteNewsIds: Set<String> = emptySet(),
    val readLaterIds: Set<String> = emptySet(),
    val historicalSourceUrls: Set<String> = emptySet(),
    val syncedAt: Long = System.currentTimeMillis(),
    val deviceName: String = ""
)

@Serializable
data class RssSource(
    val name: String,
    val url: String,
    val category: String
)

@Serializable
data class NewsItem(
    val id: String,
    val title: String,
    val link: String,
    val sourceUrl: String = "",
    val description: String,
    val content: String,
    val publishTime: Long,
    val sourceName: String,
    val category: String,
    val imageUrl: String? = null,
    val videos: List<ArticleVideo> = emptyList(),
    val fromPage: Boolean = false
)

@Serializable
data class ArticleVideo(
    val url: String,
    val poster: String? = null,
    val embedded: Boolean = false,
    val mimeType: String? = null
)

@Serializable
data class AiConfig(
    val baseUrl: String = "",
    val apiKey: String = "",
    val modelName: String = "",
    val summaryStyle: String = "简洁",
    val summaryLength: String = "中等",
    val focusCompanies: List<String> = emptyList()
)

@Serializable
data class HistoryEntry(
    val newsId: String,
    val readAt: Long,
    val title: String = "",
    val sourceName: String = "",
    val category: String = "",
    val link: String = "",
    val description: String = "",
    val publishTime: Long = 0L,
    val sourceUrl: String = ""
)

@Serializable
data class DismissedNewsEntry(
    val newsId: String,
    val dismissedAt: Long
)

@Serializable
data class OfflineArticle(
    val newsId: String,
    val item: NewsItem,
    val savedAt: Long = System.currentTimeMillis()
)

@Serializable
data class NotificationHistoryEntry(
    val id: String,
    val item: NewsItem,
    val notifiedAt: Long,
    val matchedKeywords: List<String> = emptyList(),
    val matchedSourceKeyword: String? = null
)

@Serializable
data class AiTopicSubscription(
    val name: String,
    val keywords: List<String> = emptyList(),
    val enabled: Boolean = true
)

@Serializable
data class NotificationRule(
    val includeKeywords: Set<String> = emptySet(),
    val excludeKeywords: Set<String> = emptySet(),
    val sourceKeywords: Set<String> = emptySet(),
    val quietStartHour: Int = 23,
    val quietEndHour: Int = 8
)

@Serializable
data class ReadingPrefs(
    val fontSizePx: Int = 18,
    val lineHeight: Double = 1.7,
    val paragraphSpacingPx: Int = 16,
    val highQualityImages: Boolean = true,
    val themePreset: String = "跟随系统",
    val showThumbnails: Boolean = true
)
