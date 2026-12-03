package com.worklyindia.aivoice

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Incrementally pre-indexes local docs and saved voice memories using the on-device E5 model. */
class JarvisSemanticIndexWorker(
    context: Context,
    parameters: WorkerParameters
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        if (!JarvisSemanticModelManager.isInstalled(applicationContext)) return@withContext Result.success()
        if (OfflineAiEngine().isLoaded) return@withContext Result.retry()
        try {
            val preferences = applicationContext.getSharedPreferences("chatwork_assistant_tools", Context.MODE_PRIVATE)
            val documents = runCatching {
                JSONArray(preferences.getString("imported_documents_v1", "[]") ?: "[]")
            }.getOrElse { JSONArray() }
            val chunks = buildList {
                for (index in 0 until minOf(documents.length(), 5)) {
                    val item = documents.optJSONObject(index) ?: continue
                    addAll(JarvisKnowledgeRetrieval.chunkDocument(
                        item.optString("name", "Imported document").take(180),
                        item.optString("text").take(120_000)
                    ))
                }
            }
            val memories = JarvisVoiceMemory.allItems(applicationContext).takeLast(500)
                .mapIndexed { index, value -> JarvisKnowledgeChunk("Saved JARVIS memory", index + 1, value) }
            if (JarvisSemanticRuntime.indexAll(applicationContext, chunks, "documents") == null) {
                return@withContext Result.retry()
            }
            if (JarvisSemanticRuntime.indexAll(applicationContext, memories, "personal_memory_search") == null) {
                return@withContext Result.retry()
            }
            Result.success()
        } catch (_: OutOfMemoryError) {
            JarvisSemanticRuntime.close()
            Result.retry()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK = "jarvis_semantic_local_index"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<JarvisSemanticIndexWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                    .setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK, ExistingWorkPolicy.REPLACE, request
            )
        }
    }
}
