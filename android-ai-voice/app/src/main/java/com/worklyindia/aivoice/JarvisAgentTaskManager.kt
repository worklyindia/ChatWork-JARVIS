package com.worklyindia.aivoice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Durable task journal for long-running JARVIS work.
 *
 * This stores intent, ordered steps, progress and interruption state locally.
 * It does not claim an Android action succeeded: callers must record the
 * result returned by the action implementation.
 */
object JarvisAgentTaskManager {
    enum class State { RUNNING, PAUSED, COMPLETED, FAILED, CANCELLED }
    enum class StepState { PENDING, RUNNING, SUCCEEDED, FAILED, SKIPPED }

    data class Step(
        val title: String,
        val state: StepState = StepState.PENDING,
        val result: String = ""
    )

    data class Task(
        val id: String,
        val request: String,
        val state: State,
        val steps: List<Step>,
        val createdAt: Long,
        val updatedAt: Long,
        val lastError: String = ""
    ) {
        val completedSteps: Int get() = steps.count { it.state == StepState.SUCCEEDED }
        val totalSteps: Int get() = steps.size
        val nextStepIndex: Int get() = nextRunnableJarvisStep(steps.map { it.state })
    }

    private const val PREFS = "jarvis_agent_task_journal"
    private const val ACTIVE_KEY = "active_task"
    private const val HISTORY_KEY = "task_history"
    private const val MAX_HISTORY = 10

    @Synchronized
    fun start(context: Context, request: String, stepTitles: List<String>): Task {
        require(request.isNotBlank()) { "Task request cannot be empty." }
        require(stepTitles.isNotEmpty()) { "A task must contain at least one step." }
        require(stepTitles.size <= 30) { "A task is limited to 30 steps." }
        val now = System.currentTimeMillis()
        val task = Task(
            id = UUID.randomUUID().toString(),
            request = request.take(1000),
            state = State.RUNNING,
            steps = stepTitles.map { Step(it.take(180)) },
            createdAt = now,
            updatedAt = now
        )
        save(context, task)
        return task
    }

    @Synchronized
    fun current(context: Context): Task? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(ACTIVE_KEY, null)?.let(::decode)

    /** Remove a stale paused task when a genuinely new request arrives. */
    @Synchronized
    fun discardPaused(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val active = current(context) ?: return false
        if (active.state != State.PAUSED) return false
        val old = runCatching { JSONArray(prefs.getString(HISTORY_KEY, "[]") ?: "[]") }
            .getOrElse { JSONArray() }
        val kept = JSONArray()
        for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            if (item.optString("id") != active.id) kept.put(item)
        }
        check(prefs.edit().remove(ACTIVE_KEY).putString(HISTORY_KEY, kept.toString()).commit()) {
            "Could not clear the superseded paused task."
        }
        return true
    }

    @Synchronized
    fun appendSteps(context: Context, stepTitles: List<String>): Task =
        updateTask(context) { task ->
            require(task.state == State.RUNNING) { "Only a running task can accept checkpoints." }
            require(stepTitles.isNotEmpty()) { "At least one checkpoint is required." }
            require(task.steps.size + stepTitles.size <= 30) { "Task checkpoint limit reached." }
            task.copy(steps = task.steps + stepTitles.map { Step(it.take(180)) })
        }

    @Synchronized
    fun markStepRunning(context: Context, index: Int): Task =
        updateStep(context, index) { it.copy(state = StepState.RUNNING, result = "") }

    @Synchronized
    fun markStepResult(context: Context, index: Int, success: Boolean, result: String): Task =
        updateStep(context, index) {
            it.copy(state = if (success) StepState.SUCCEEDED else StepState.FAILED, result = result.take(800))
        }

    @Synchronized
    fun markStepSkipped(context: Context, index: Int, reason: String): Task =
        updateStep(context, index) {
            it.copy(state = StepState.SKIPPED, result = reason.take(800))
        }

    /** Reset an in-flight step after a process restart; it must be re-planned against the live screen. */
    @Synchronized
    fun prepareForResume(context: Context): Task = updateTask(context) { task ->
        require(task.state == State.PAUSED) { "Only a paused task can be resumed." }
        val reset = task.steps.map { step ->
            val recoveredState = recoverJarvisStepState(step.state)
            if (recoveredState != step.state) step.copy(
                state = recoveredState,
                result = "Interrupted; screen must be re-checked."
            ) else step
        }
        task.copy(state = State.RUNNING, steps = reset, lastError = "")
    }

    @Synchronized
    fun pause(context: Context, reason: String = "Paused by user"): Task =
        updateTask(context) { it.copy(state = State.PAUSED, lastError = reason.take(300)) }

    @Synchronized
    fun resume(context: Context): Task = prepareForResume(context)

    @Synchronized
    fun complete(context: Context): Task =
        updateTask(context) {
            check(canCompleteJarvisTask(it.steps.map { step -> step.state })) {
                "Cannot complete a task while steps remain unfinished or failed."
            }
            it.copy(state = State.COMPLETED, lastError = "")
        }

    @Synchronized
    fun fail(context: Context, error: String): Task =
        updateTask(context) { it.copy(state = State.FAILED, lastError = error.take(800)) }

    @Synchronized
    fun cancel(context: Context): Task =
        updateTask(context) { it.copy(state = State.CANCELLED, lastError = "Cancelled by user") }

    /**
     * Refresh the journal heartbeat while the foreground agent is actively working.
     * It never changes task state or step results.
     */
    @Synchronized
    fun heartbeat(context: Context): Boolean {
        val task = current(context) ?: return false
        if (task.state != State.RUNNING) return false
        save(context, task.copy(updatedAt = System.currentTimeMillis()))
        return true
    }

    /** On process restart, convert an interrupted RUNNING task into PAUSED for safe recovery. */
    @Synchronized
    fun recoverInterrupted(context: Context): Task? {
        val task = current(context) ?: return null
        return if (task.state == State.RUNNING) {
            updateTask(context) { it.copy(state = State.PAUSED, lastError = "App restarted; review and resume the pending step.") }
        } else task
    }


    /** Atomically recover only the exact journal snapshot the supervisor observed as stale. */
    @Synchronized
    fun recoverInterruptedIfStale(
        context: Context,
        expectedTaskId: String,
        expectedUpdatedAt: Long,
        staleAfterMs: Long,
        now: Long = System.currentTimeMillis()
    ): Task? {
        val current = current(context) ?: return null
        if (current.id != expectedTaskId || current.updatedAt != expectedUpdatedAt ||
            current.state != State.RUNNING || now - current.updatedAt < staleAfterMs
        ) return null
        return updateTask(context) {
            it.copy(state = State.PAUSED, lastError = "Background supervisor paused a stale task; review the screen before resuming.")
        }
    }

    private fun updateStep(context: Context, index: Int, transform: (Step) -> Step): Task =
        updateTask(context) { task ->
            require(index in task.steps.indices) { "Task step index is out of range." }
            require(task.state == State.RUNNING) { "Task is not running." }
            task.copy(steps = task.steps.toMutableList().also { it[index] = transform(it[index]) })
        }

    private fun updateTask(context: Context, transform: (Task) -> Task): Task {
        val current = current(context) ?: error("There is no active JARVIS task.")
        val updated = transform(current).copy(updatedAt = System.currentTimeMillis())
        save(context, updated)
        return updated
    }

    private fun save(context: Context, task: Task) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previousTask = prefs.getString(ACTIVE_KEY, null)?.let(::decode)
        val old = prefs.getString(HISTORY_KEY, "[]") ?: "[]"
        val previousHistory = runCatching { JSONArray(old) }.getOrElse { JSONArray() }
        // Keep only the latest snapshot for each task ID, not every checkpoint update.
        val history = JSONArray()
        for (i in 0 until previousHistory.length()) {
            val item = previousHistory.optJSONObject(i) ?: continue
            if (item.optString("id") != task.id) history.put(item)
        }
        history.put(encode(task))
        val trimmedHistory = if (history.length() > MAX_HISTORY) {
            JSONArray().apply {
                for (i in (history.length() - MAX_HISTORY) until history.length()) {
                    put(history.getJSONObject(i))
                }
            }
        } else history
        check(prefs.edit().putString(ACTIVE_KEY, encode(task).toString())
            .putString(HISTORY_KEY, trimmedHistory.toString()).commit()) {
            "Could not save JARVIS task progress."
        }
        runCatching { JarvisTaskUpdateNotifier.publish(context, previousTask, task) }
    }

    private fun encode(task: Task) = JSONObject()
        .put("id", task.id)
        .put("request", task.request)
        .put("state", task.state.name)
        .put("createdAt", task.createdAt)
        .put("updatedAt", task.updatedAt)
        .put("lastError", task.lastError)
        .put("steps", JSONArray().apply {
            task.steps.forEach { step ->
                put(JSONObject().put("title", step.title).put("state", step.state.name).put("result", step.result))
            }
        })

    private fun decode(value: String): Task? = runCatching { decode(JSONObject(value)) }.getOrNull()

    private fun decode(value: JSONObject): Task {
        val array = value.optJSONArray("steps") ?: JSONArray()
        val steps = (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            Step(
                title = item.optString("title"),
                state = runCatching { StepState.valueOf(item.optString("state")) }.getOrDefault(StepState.PENDING),
                result = item.optString("result")
            )
        }
        return Task(
            id = value.getString("id"),
            request = value.getString("request"),
            state = runCatching { State.valueOf(value.optString("state")) }.getOrDefault(State.PAUSED),
            steps = steps,
            createdAt = value.optLong("createdAt"),
            updatedAt = value.optLong("updatedAt"),
            lastError = value.optString("lastError")
        )
    }

}
