package com.worklyindia.aivoice

/** Pure task-journal invariants shared by recovery code and JVM tests. */
internal fun nextRunnableJarvisStep(states: List<JarvisAgentTaskManager.StepState>): Int =
    states.indexOfFirst {
        it == JarvisAgentTaskManager.StepState.PENDING ||
            it == JarvisAgentTaskManager.StepState.RUNNING
    }

internal fun recoverJarvisStepState(state: JarvisAgentTaskManager.StepState): JarvisAgentTaskManager.StepState =
    if (state == JarvisAgentTaskManager.StepState.RUNNING) {
        JarvisAgentTaskManager.StepState.PENDING
    } else state

internal fun canCompleteJarvisTask(states: List<JarvisAgentTaskManager.StepState>): Boolean =
    states.all {
        it == JarvisAgentTaskManager.StepState.SUCCEEDED ||
            it == JarvisAgentTaskManager.StepState.SKIPPED
    }
