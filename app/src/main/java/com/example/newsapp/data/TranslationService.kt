package com.example.newsapp.data

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class ChineseArticle(val title: String, val paragraphs: List<Paragraph>, val local: Boolean)

private val address = Regex(
    """(?i)(?:https?://|www\.)[^\s\u3000-\u30ff\u3400-\u9fff\uff00-\uffef]+|\b[\w.+-]+@[\w.-]+\.[a-z]{2,}"""
)
private val nonEnglish = Regex(address.pattern + """|[^\u0000-\u024f\u1e00-\u1eff\u2000-\u206f\u20a0-\u20cf]+""")
private val englishPhrase = Regex("""[a-zA-Z]+\s+[a-zA-Z]+""")
private val plain = RunStyle()
private val fullWidth = mapOf(',' to "，", ';' to "；", ':' to "：", '!' to "！", '?' to "？", '.' to "。")
private val chinesePunctuation = Regex("""(?<=[\u3400-\u9fff])[,;:!?][ \t]*|[,;:!?][ \t]*(?=[\u3400-\u9fff])|(?<=[\u3400-\u9fff])\.(?=\s|$)""")

private fun String.hasHan() = any { it in '\u3400'..'\u9fff' }

private fun String.polishPunctuation(): String = replace(chinesePunctuation) { match ->
    fullWidth.getValue(match.value.first())
}

// Copy addresses, code and Chinese verbatim, including acronyms in a Chinese sentence.
private fun translateText(
    text: String, local: Boolean, mixed: Boolean, convert: (String) -> String
): String = buildString {
    fun appendPhrase(phrase: String) {
        val english = phrase.any { it in 'a'..'z' || it in 'A'..'Z' }
        val otherLanguage = !local && phrase.any { it.isLetter() && it !in '\u0000'..'\u024f' && it !in '\u3400'..'\u9fff' }
        if (!otherLanguage && (!english || mixed && !englishPhrase.containsMatchIn(phrase))) {
            append(phrase)
            return
        }
        append(phrase.takeWhile(Char::isWhitespace))
        for (piece in translationPieces(phrase.trim())) {
            val trimmed = piece.trim()
            if (trimmed.any(Char::isLetter)) append(convert(trimmed)) else append(piece)
        }
        append(phrase.takeLastWhile(Char::isWhitespace))
    }

    val skip = if (local) nonEnglish else address
    var start = 0
    for (match in skip.findAll(text)) {
        appendPhrase(text.substring(start, match.range.first))
        append(match.value)
        start = match.range.last + 1
    }
    appendPhrase(text.substring(start))
}

// Reattach emphasis and links only when the translated phrase has one unambiguous match.
// Otherwise keep each independently translated run with its original styling.
private fun alignRuns(whole: String, runs: List<TextRun>): List<TextRun> {
    val aligned = mutableListOf<TextRun>()
    var start = 0
    for (run in runs) {
        if (run.style == plain) continue
        val phrase = run.text.trim()
        val at = whole.indexOf(phrase)
        if (phrase.isEmpty() || at < start || at != whole.lastIndexOf(phrase)) return runs
        if (at > start) aligned += TextRun(whole.substring(start, at))
        aligned += run.copy(text = phrase)
        start = at + phrase.length
    }
    if (start < whole.length) aligned += TextRun(whole.substring(start))
    return aligned
}

private fun Paragraph.mapText(local: Boolean, convert: (String) -> String): Paragraph {
    if (format.kind == BlockKind.Code || text.isBlank()) return this
    if (table.isNotEmpty()) return tableParagraph(table.map { row ->
        row.map { cell -> translateText(cell, local, cell.hasHan(), convert) }
    })
    val mixed = text.hasHan()
    if (runs.isEmpty()) return copy(text = translateText(text, local, mixed, convert))
    val translated = runs.map { run ->
        if (run.style.code) run else run.copy(text = translateText(run.text, local, mixed, convert))
    }
    val useSentence = local && !mixed && runs.size > 1 && text.length <= 1000 &&
        runs.any { it.style == plain } && runs.none { it.style.code }
    val styled = if (useSentence) alignRuns(translateText(text, true, false, convert), translated) else translated
    return copy(text = styled.joinToString("") { it.text }, runs = styled)
}

// Keep sentence boundaries where possible. Some feeds put an entire article in one paragraph.
internal fun translationPieces(text: String): List<String> {
    val parts = mutableListOf<String>()
    var start = 0
    while (text.length - start > 1000) {
        val limit = start + 1000
        val boundary = text.lastIndexOfAny(charArrayOf('.', '!', '?', '\n', '。', '！', '？'), limit - 1)
        val word = text.lastIndexOf(' ', limit - 1)
        val end = when {
            boundary > start + 480 -> boundary + 1
            word > start + 480 -> word + 1
            text[limit - 1].isHighSurrogate() -> limit - 1
            else -> limit
        }
        parts += text.substring(start, end)
        start = end
    }
    parts += text.substring(start)
    return parts
}

internal fun translationBatches(texts: List<String>): List<List<String>> {
    val batches = mutableListOf<List<String>>()
    var group = mutableListOf<String>()
    var length = 0
    for (text in texts) {
        if (length + text.length > 3200 || group.size == 24) {
            batches += group
            group = mutableListOf()
            length = 0
        }
        group += text
        length += text.length
    }
    if (group.isNotEmpty()) batches += group
    return batches
}

internal class TranslationService(
    private val ai: AiService,
    cacheDir: File,
    private val onDevice: suspend (List<String>, (String) -> Unit) -> List<String>
) {
    private val directory = File(cacheDir, "translations")

    suspend fun translate(
        title: String, paragraphs: List<Paragraph>, config: AiConfig?, progress: (String) -> Unit
    ): ChineseArticle = withContext(Dispatchers.Default) {
        val local = config == null
        fun mapArticle(convert: (String) -> String) = ChineseArticle(
            translateText(title, local, title.hasHan(), convert),
            paragraphs.map { it.mapText(local, convert) },
            local
        )
        val distinct = linkedSetOf<String>()
        mapArticle { source ->
            distinct += source
            source
        }
        val texts = distinct.toList()
        if (texts.isEmpty()) throw IOException(if (local) "这篇新闻没有可翻译的英文" else "这篇新闻已经是中文")
        val engine = if (config == null) "firefox-en-zh-hans-3.0-beam4" else config.baseUrl + "|" + config.modelName
        val key = MessageDigest.getInstance("SHA-256").digest(
            (engine + "\n" + Json.encodeToString(texts)).toByteArray()
        ).joinToString("") { "%02x".format(it) }
        val file = File(directory, "$key.json")
        val cached = withContext(Dispatchers.IO) { load(file, texts.size) }
        val result = cached ?: if (config == null) {
            // A standalone article such as "the" can disappear in Chinese, especially beside a link.
            onDevice(texts, progress).mapIndexed { index, translation ->
                val word = texts.getOrNull(index)
                if (translation.isBlank() && word != null && word.length <= 16 && word.none(Char::isWhitespace)) {
                    word
                } else translation
            }
        } else {
            val batches = translationBatches(texts)
            batches.flatMapIndexed { index, batch ->
                progress("AI 翻译 · ${index + 1}/${batches.size}")
                ai.translate(config, batch)
            }
        }
        if (result.size != texts.size || result.any { it.isBlank() }) throw IOException("译文不完整，请重试")
        currentCoroutineContext().ensureActive()
        if (cached == null) withContext(Dispatchers.IO) { save(file, result) }
        val dictionary = texts.zip(result.map { it.trim().polishPunctuation() }).toMap()
        mapArticle { dictionary.getValue(it) }
    }

    private fun load(file: File, count: Int): List<String>? {
        if (!file.isFile) return null
        return runCatching { Json.decodeFromString<List<String>>(file.readText()) }.getOrNull()
            ?.takeIf { it.size == count && it.all(String::isNotBlank) }
    }

    private fun save(file: File, result: List<String>) {
        // Cache failures should never discard a translation that has already completed.
        try {
            directory.mkdirs()
            val temp = File.createTempFile("article", ".tmp", directory)
            try {
                temp.writeText(Json.encodeToString(result))
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                temp.delete()
            }
            directory.listFiles()?.filter { it.extension == "json" }?.sortedByDescending { it.lastModified() }
                ?.drop(40)?.forEach { it.delete() }
        } catch (_: IOException) {
            // The in-memory copy remains available.
        }
    }
}
