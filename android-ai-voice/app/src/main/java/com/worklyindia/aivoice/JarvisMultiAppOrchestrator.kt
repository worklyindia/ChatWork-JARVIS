package com.worklyindia.aivoice

/**
 * Sequential multi-app execution coordinator.
 *
 * It delegates actual Android actions to existing production handlers. Every
 * step must pass preflight, risk confirmation where required, and post-action
 * verification before the next step is allowed to run. It never retries a
 * potentially side-effecting action automatically.
 */
class JarvisMultiAppOrchestrator(
    private val executor: StepExecutor,
    private val verifier: StepVerifier,
    private val confirmer: RiskConfirmer
) {
    data class Step(val id: String, val action: String, val targetApp: String, val requiresConfirmation: Boolean = false) {
        init {
            require(id.matches(Regex("[a-zA-Z0-9_.-]{1,64}")))
            require(action.isNotBlank() && action.length <= 500)
            require(targetApp.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+){1,7}")))
        }
    }

    data class StepResult(val stepId: String, val status: Status, val detail: String)
    enum class Status { COMPLETED, NEEDS_CONFIRMATION, FAILED, CANCELLED }

    interface StepExecutor {
        /** Executes one action using a registered native handler, never arbitrary model code. */
        fun execute(step: Step): Boolean
    }
    interface StepVerifier {
        /** Must inspect app/UI or an authoritative result, not merely trust execute()'s return value. */
        fun verify(step: Step): Boolean
    }
    interface RiskConfirmer { fun confirm(step: Step): Boolean }

    fun run(steps: List<Step>, isCancelled: () -> Boolean = { false }): List<StepResult> {
        require(steps.size in 1..12) { "A multi-app task must contain 1 to 12 concrete steps." }
        require(steps.map { it.id }.toSet().size == steps.size) { "Step identifiers must be unique." }
        val results = ArrayList<StepResult>(steps.size)
        for (step in steps) {
            if (isCancelled()) {
                results += StepResult(step.id, Status.CANCELLED, "Task cancellation requested.")
                break
            }
            if (step.requiresConfirmation && !confirmer.confirm(step)) {
                results += StepResult(step.id, Status.NEEDS_CONFIRMATION, "User did not approve this action.")
                break
            }
            val executed = runCatching { executor.execute(step) }.getOrDefault(false)
            if (!executed) {
                results += StepResult(step.id, Status.FAILED, "Action handler failed; later steps were not run.")
                break
            }
            val verified = runCatching { verifier.verify(step) }.getOrDefault(false)
            if (!verified) {
                results += StepResult(step.id, Status.FAILED, "Action result was not verified; no automatic retry was attempted.")
                break
            }
            results += StepResult(step.id, Status.COMPLETED, "Action completed and verified.")
        }
        return results
    }
}
