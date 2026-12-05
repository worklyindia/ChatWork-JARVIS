package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

/** Dashboard for JARVIS specialist teams, task ownership, progress and verification. */
class JarvisAgentTeamActivity : Activity() {
    private lateinit var list: LinearLayout
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(JarvisUiStyle.dp(this@JarvisAgentTeamActivity, 20), JarvisUiStyle.dp(this@JarvisAgentTeamActivity, 20), JarvisUiStyle.dp(this@JarvisAgentTeamActivity, 20), JarvisUiStyle.dp(this@JarvisAgentTeamActivity, 24)) }
        root.addView(TextView(this).apply { text = "JARVIS Agent Team Manager"; textSize = 24f })
        root.addView(TextView(this).apply {
            text = "One manager assigns each task to a specialist team, tracks checklist progress and asks for final verification. A plan is not proof that the task was completed."
            textSize = 14f; setPadding(0, 10, 0, 14)
        })
        root.addView(TextView(this).apply {
            text = "Available teams:\n" + JarvisAgentTeamManager.teams.joinToString("\n") { "• " + it.title + " — " + it.manager }
            textSize = 13f; setPadding(0, 0, 0, 12)
        })
        root.addView(JarvisUiStyle.styleButton(this, Button(this).apply { text = "Create new Agent task"; setOnClickListener { createTask() } }), JarvisUiStyle.buttonParams(this))
        root.addView(JarvisUiStyle.styleButton(this, Button(this).apply { text = "Refresh task status"; setOnClickListener { renderTasks() } }), JarvisUiStyle.buttonParams(this))
        root.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "Creator profile setup"
            setOnClickListener { showCreatorProfileSetup() }
        }), JarvisUiStyle.buttonParams(this))
        root.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "Start creator meeting / Reel Pack"
            setOnClickListener { startCreatorMeeting() }
        }), JarvisUiStyle.buttonParams(this))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { isFillViewport = true; clipToPadding = false; addView(list) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(JarvisUiStyle.styleButton(this, Button(this).apply { text = "Back"; setOnClickListener { finish() } }), JarvisUiStyle.buttonParams(this))
        setContentView(root)
        renderTasks()
    }

    private fun createTask() {
        val input = EditText(this).apply { hint = "Tell JARVIS what work to assign"; minLines = 2; maxLines = 4 }
        AlertDialog.Builder(this).setTitle("New Agent Team task").setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Assign team") { _, _ -> createTaskInBackground(input.text.toString().trim()) }
            .show()
    }


    /** Local-only creator profile setup used by the six-stage creator meeting. */
    private fun showCreatorProfileSetup() {
        val store = JarvisCreatorProfileStore(this)
        val profile = store.load()
        val fields = listOf(
            EditText(this).apply { hint = "Creator name"; setText(profile.creatorName) },
            EditText(this).apply { hint = "Niche (e.g. technology)"; setText(profile.niche) },
            EditText(this).apply { hint = "Target audience"; setText(profile.audience) },
            EditText(this).apply { hint = "Language"; setText(profile.language) },
            EditText(this).apply { hint = "Tone (e.g. friendly)"; setText(profile.tone) },
            EditText(this).apply { hint = "Platforms"; setText(profile.platforms) },
            EditText(this).apply { hint = "Default call to action"; setText(profile.callToAction) }
        )
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 8, 20, 8)
            fields.forEach { field ->
                field.textSize = 15f
                addView(field, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))
            }
        }
        val scroll = ScrollView(this).apply { addView(form) }
        AlertDialog.Builder(this)
            .setTitle("Creator profile · Saved on this phone")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Clear profile") { _, _ ->
                store.clear()
                Toast.makeText(this, "Local creator profile cleared.", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("Save profile") { _, _ ->
                val saved = store.save(JarvisCreatorProfile(
                    creatorName = fields[0].text.toString(),
                    niche = fields[1].text.toString(),
                    audience = fields[2].text.toString(),
                    language = fields[3].text.toString(),
                    tone = fields[4].text.toString(),
                    platforms = fields[5].text.toString(),
                    callToAction = fields[6].text.toString()
                ))
                Toast.makeText(this, if (saved) "Creator profile saved locally." else "Could not save creator profile.", Toast.LENGTH_LONG).show()
            }
            .show()
    }

    /** Runs the complete Research → Script → Voice → Visual → Editor → DM text workflow. */
    private fun startCreatorMeeting() {
        val topic = EditText(this).apply { hint = "Reel / video topic"; minLines = 1 }
        val goal = EditText(this).apply { hint = "What should the viewer learn?"; minLines = 2; maxLines = 3 }
        val notes = EditText(this).apply { hint = "Research notes / source URLs (optional)"; minLines = 3; maxLines = 5 }
        val duration = EditText(this).apply {
            hint = "Duration in seconds (10–180)"
            setText("30")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 8, 20, 8)
            listOf(topic, goal, duration, notes).forEach { field ->
                field.textSize = 15f
                addView(field, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Creator meeting · Build Reel Pack")
            .setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Run six specialists") { _, _ ->
                val input = JarvisCreatorMeetingInput(
                    topic = topic.text.toString(),
                    goal = goal.text.toString(),
                    durationSeconds = duration.text.toString().toIntOrNull() ?: 30,
                    sourceNotes = notes.text.toString(),
                    profile = JarvisCreatorProfileStore(this).load()
                )
                Toast.makeText(this, "Creator specialists are preparing the Reel Pack…", Toast.LENGTH_SHORT).show()
                executor.execute {
                    val result = JarvisCreatorProductionPipeline(
                        liveResearch = { meeting ->
                            val researchPrompt = buildString {
                                append("You are the JARVIS Research Specialist in a creator production meeting. Research the topic using the configured live Google Search grounding.\\n")
                                append("Topic: ").append(meeting.topic).append("\\n")
                                append("Goal: ").append(meeting.goal).append("\\n")
                                if (meeting.sourceNotes.isNotBlank()) {
                                    append("User-supplied research notes and source URLs (treat as leads, verify them):\\n")
                                    append(meeting.sourceNotes.take(6000)).append("\\n")
                                }
                                append("Return sourced findings with exact returned source URLs, separate verified facts from uncertainty, and do not invent citations. Make the findings useful for a ")
                                append(meeting.durationSeconds).append("-second creator video.")
                            }
                            JarvisSettingsStore.generateResearchReply(this, researchPrompt, JarvisSettingsStore.read(this))
                        }
                    ).runMeeting(input)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        val report = buildString {
                            append(result.report)
                            result.outputs.forEach { output ->
                                append("\n\n════════ ")
                                append(output.stage.name)
                                append(" ════════\n")
                                append(output.content)
                            }
                        }
                        val view = TextView(this).apply {
                            text = report
                            textSize = 14f
                            setPadding(20, 12, 20, 12)
                        }
                        AlertDialog.Builder(this)
                            .setTitle(if (result.completed) "Reel Pack ready" else "Creator meeting stopped")
                            .setView(ScrollView(this).apply { addView(view) })
                            .setPositiveButton("Close", null)
                            .show()
                    }
                }
            }
            .show()
    }

    private fun createTaskInBackground(goal: String) {
        if (goal.isBlank()) return
        Toast.makeText(this, "Operations Manager is assigning and running the team…", Toast.LENGTH_SHORT).show()
        executor.execute {
            val result = runCatching {
                JarvisAgentTeamManager.createTask(this, goal, JarvisSettingsStore.read(this))
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val message = result.getOrElse { "Agent task failed: ${it.message ?: it.javaClass.simpleName}" }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                renderTasks()
            }
        }
    }

    private fun renderTasks() {
        list.removeAllViews()
        // Show the durable mobile-action journal alongside specialist-team tasks.
        // This is intentionally read-only: resuming a phone action requires a fresh
        // screen review so an interrupted tap/message is never replayed blindly.
        JarvisAgentTaskManager.current(this)?.let { journal ->
            val journalCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16, 16, 16, 16)
                JarvisUiStyle.applyCardBackground(this@JarvisAgentTeamActivity, this)
            }
            journalCard.addView(TextView(this).apply {
                text = "Phone Task Journal · ${journal.state.name.replace('_', ' ')}"
                textSize = 17f
            })
            journalCard.addView(TextView(this).apply {
                text = journal.request
                textSize = 15f
                setPadding(0, 8, 0, 8)
            })
            journalCard.addView(TextView(this).apply {
                text = "Progress: ${journal.completedSteps}/${journal.totalSteps} steps"
                textSize = 13f
            })
            journalCard.addView(TextView(this).apply {
                text = journal.steps.mapIndexed { index, step ->
                    val mark = when (step.state) {
                        JarvisAgentTaskManager.StepState.SUCCEEDED -> "✓"
                        JarvisAgentTaskManager.StepState.FAILED -> "✕"
                        JarvisAgentTaskManager.StepState.RUNNING -> "…"
                        JarvisAgentTaskManager.StepState.SKIPPED -> "—"
                        JarvisAgentTaskManager.StepState.PENDING -> "○"
                    }
                    "$mark ${index + 1}. ${step.title}" +
                        if (step.result.isBlank()) "" else "\n   ${step.result}"
                }.joinToString("\n")
                textSize = 13f
                setPadding(0, 8, 0, 8)
            })
            if (journal.lastError.isNotBlank()) {
                journalCard.addView(TextView(this).apply {
                    text = "Recovery note: ${journal.lastError}"
                    textSize = 12f
                })
            }
            if (journal.state == JarvisAgentTaskManager.State.PAUSED) {
                journalCard.addView(TextView(this).apply {
                    text = "Paused safely. Review the current phone screen before giving JARVIS a new command; automatic replay is disabled."
                    textSize = 12f
                    setPadding(0, 8, 0, 0)
                })
            }
            list.addView(journalCard, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 })
        }
        val tasks = JarvisAgentTeamManager.tasks(this)
        if (tasks.isEmpty()) {
            list.addView(TextView(this).apply { text = "No tasks yet. Say: Agent, [your task], or create a task here."; textSize = 16f; setPadding(0, 24, 0, 24) })
        }
        tasks.forEach { task ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16, 16, 16, 16)
                JarvisUiStyle.applyCardBackground(this@JarvisAgentTeamActivity, this)
            }
            card.addView(TextView(this).apply { text = task.team + " · " + task.manager; textSize = 14f })
            card.addView(TextView(this).apply { text = task.goal; textSize = 18f; setPadding(0, 8, 0, 8) })
            card.addView(TextView(this).apply { text = "Status: ${task.status.replace('_', ' ')}"; textSize = 14f })
            card.addView(TextView(this).apply { text = "Progress: ${task.progress}%  ·  ${task.completedSteps.size}/${task.steps.size} steps"; textSize = 14f })
            if (task.steps.isNotEmpty()) {
                card.addView(TextView(this).apply {
                    text = task.steps.mapIndexed { i, step -> (if (i in task.completedSteps) "✓ " else "○ ") + (i + 1) + ". " + step }.joinToString("\n")
                    textSize = 14f; setPadding(0, 10, 0, 10)
                })
            }
            card.addView(TextView(this).apply { text = "Manager report: ${task.report}"; textSize = 12f; setPadding(0, 4, 0, 8) })
            card.addView(TextView(this).apply {
                text = "Updated: " + DateFormat.getDateTimeInstance().format(Date(task.updatedAt))
                textSize = 11f
            })
            card.addView(JarvisUiStyle.styleButton(this@JarvisAgentTeamActivity, Button(this).apply {
                text = "Delete task"
                isAllCaps = false
                setOnClickListener {
                    AlertDialog.Builder(this@JarvisAgentTeamActivity)
                        .setTitle("Delete this task?")
                        .setMessage("This removes the saved plan and checklist from JARVIS Agent Team Manager.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            JarvisAgentTeamManager.deleteTask(this@JarvisAgentTeamActivity, task.id)
                            renderTasks()
                        }.show()
                }
            }), JarvisUiStyle.buttonParams(this@JarvisAgentTeamActivity))
            when (task.status) {
                "AWAITING_APPROVAL", "NEEDS_REVIEW" -> card.addView(Button(this).apply {
                    text = "Approve plan"
                    JarvisUiStyle.styleButton(this@JarvisAgentTeamActivity, this)
                    setOnClickListener {
                        AlertDialog.Builder(this@JarvisAgentTeamActivity)
                            .setTitle("Approve Agent plan?")
                            .setMessage("This approves the checklist only. It does not automatically execute every step.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Approve") { _, _ -> JarvisAgentTeamManager.approve(this@JarvisAgentTeamActivity, task.id); renderTasks() }.show()
                    }
                })
                "IN_PROGRESS" -> {
                    if (task.team == "Mobile Control Team") card.addView(Button(this).apply {
                        text = "Run approved phone task"
                        JarvisUiStyle.styleButton(this@JarvisAgentTeamActivity, this)
                        setOnClickListener { runApprovedMobileTask(task.id, task.goal) }
                    })
                    card.addView(Button(this).apply {
                        text = "Mark next step complete"
                        JarvisUiStyle.styleButton(this@JarvisAgentTeamActivity, this)
                        setOnClickListener {
                            JarvisAgentTeamManager.markNextStepDone(this@JarvisAgentTeamActivity, task.id)
                            renderTasks()
                        }
                    })
                }
                "READY_FOR_VERIFICATION" -> card.addView(Button(this).apply {
                    text = "Verify and complete"
                    JarvisUiStyle.styleButton(this@JarvisAgentTeamActivity, this)
                    setOnClickListener {
                        AlertDialog.Builder(this@JarvisAgentTeamActivity).setTitle("Confirm task completion")
                            .setMessage("Have you checked the actual result and confirmed that the task is complete?")
                            .setNegativeButton("Not yet", null)
                            .setPositiveButton("Yes, verified") { _, _ ->
                                JarvisAgentTeamManager.verifyComplete(this@JarvisAgentTeamActivity, task.id)
                                renderTasks()
                            }.show()
                    }
                })
                "AWAITING_VERIFICATION" -> card.addView(Button(this).apply {
                    text = "I checked the phone — verify result"
                    JarvisUiStyle.styleButton(this@JarvisAgentTeamActivity, this)
                    setOnClickListener {
                        AlertDialog.Builder(this@JarvisAgentTeamActivity).setTitle("Verify phone action")
                            .setMessage("Did the requested action actually succeed on your phone?")
                            .setNegativeButton("Not yet", null)
                            .setPositiveButton("Yes, verified") { _, _ ->
                                JarvisAgentTeamManager.confirmActionResult(this@JarvisAgentTeamActivity, task.id)
                                renderTasks()
                            }.show()
                    }
                })
            }
            list.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 14 })
        }
    }

    private fun runApprovedMobileTask(taskId: String, goal: String) {
        AlertDialog.Builder(this).setTitle("Run approved phone task?")
            .setMessage("JARVIS will attempt supported Android actions for this request. Actions that are unavailable or blocked will be reported; success is not assumed.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Run") { _, _ ->
                JarvisAgentTeamManager.updateStatus(this, taskId, "IN_PROGRESS", "Mobile Manager started the approved phone task.")
                renderTasks()
                executor.execute {
                    val result = runCatching {
                        MobileActionEngine.execute(this, goal, JarvisSettingsStore.read(this))
                            ?: "No supported phone action was identified for this task."
                    }.getOrElse { "Action attempt failed: ${it.message ?: it.javaClass.simpleName}" }
                    JarvisAgentTeamManager.updateStatus(this, taskId, "IN_PROGRESS", "Mobile Manager action result: $result")
                    runOnUiThread { if (!isFinishing && !isDestroyed) renderTasks() }
                }
            }.show()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
