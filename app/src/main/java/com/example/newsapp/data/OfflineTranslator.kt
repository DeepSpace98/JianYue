package com.example.newsapp.data

import android.content.Context
import android.util.Log
import androidx.concurrent.futures.await
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import java.io.DataInputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// WebView permits one connected sandbox per app process. Closing it releases the model heap.
private val sandboxLock = Mutex()
private const val unsupported = "本机翻译需要更新系统 WebView，也可以使用 AI 翻译"

internal class OfflineTranslator(private val context: Context) {
    private val assets = context.assets

    suspend fun translate(texts: List<String>, progress: (String) -> Unit): List<String> =
        withContext(Dispatchers.IO) {
            progress("正在加载本机英译中模型…")
            try {
                sandboxLock.withLock {
                    if (!JavaScriptSandbox.isSupported()) throw IOException(unsupported)
                    // Always acquire ownership of the connection so cancellation can close it.
                    val sandbox = withContext(NonCancellable) {
                        withTimeoutOrNull(15_000L) {
                            JavaScriptSandbox.createConnectedInstanceAsync(context).await()
                        }
                    } ?: throw IOException("本机翻译启动超时，请重试")
                    sandbox.use {
                        currentCoroutineContext().ensureActive()
                        if (!it.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_WASM_COMPILATION) ||
                            !it.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_PROVIDE_CONSUME_ARRAY_BUFFER) ||
                            !it.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_PROMISE_RETURN)) {
                            throw IOException(unsupported)
                        }
                        it.createIsolate().use { isolate ->
                            isolate.initialize()
                            val batches = translationBatches(texts)
                            batches.flatMapIndexed { index, batch ->
                                currentCoroutineContext().ensureActive()
                                progress("本机翻译 · ${index + 1}/${batches.size}")
                                // Article text crosses the process boundary as data only.
                                val data = Json.encodeToString(batch).toByteArray(Charsets.UTF_16LE)
                                isolate.provideNamedData("batch$index", data)
                                val result = isolate.evaluate("translateBatch('batch$index')")
                                Json.decodeFromString<List<String>>(result).also { translated ->
                                    if (translated.size != batch.size) throw IOException("本机译文不完整，请重试")
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                Log.w("OfflineTranslator", "Translation failed: ${e.javaClass.simpleName}")
                throw IOException("本机翻译暂时不可用，请重试或使用 AI 翻译", e)
            }
        }

    private suspend fun JavaScriptIsolate.evaluate(script: String): String =
        withTimeoutOrNull(60_000L) { evaluateJavaScriptAsync(script).await() }
            ?: throw IOException("本机翻译超时，请重试")

    private suspend fun JavaScriptIsolate.initialize() {
        fun script(file: String) = assets.open("translation/$file").bufferedReader().use { it.readText() }
        val wasm = assets.open("translation/bergamot-translator.wasm").use { it.readBytes() }
        provideNamedData("engine", wasm)
        evaluate(script("bergamot-translator.js") + "\n" + script("bridge.js") + "\nengineReady")
        loadWeights("model.enzh.intgemm.alphas.bin")
        loadWeights("lex.50.50.enzh.s2t.bin")
        loadWeights("srcvocab.enzh.spm")
        loadWeights("trgvocab.enzh.spm")
        evaluate("prepareModel()")
    }

    private suspend fun JavaScriptIsolate.loadWeights(file: String) {
        val name = file.substringBefore('.')
        DataInputStream(assets.open("translation/$file")).use { input ->
            val size = input.available()
            var offset = 0
            while (offset < size) {
                currentCoroutineContext().ensureActive()
                val bytes = ByteArray(minOf(2 * 1024 * 1024, size - offset))
                input.readFully(bytes)
                provideNamedData("$name$offset", bytes)
                evaluate("addWeights('$name', $offset, $size)")
                offset += bytes.size
            }
        }
    }
}
