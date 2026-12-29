package io.theficos.usuals.llm

/** Diagnostics are data. The app owns all display copy. */
data class ModelProblem(
    val kind: Kind,
    val httpCode: Int? = null,
    val excerpt: String? = null,
) {
    enum class Kind {
        UNREACHABLE, TIMEOUT, KEY_REJECTED, NOT_FOUND, RATE_LIMITED, HTTP_ERROR,
        EMPTY_REPLY, NOT_JSON, ANSWER_CUT, UNSUPPORTED_PROVIDER, MISSING_ENDPOINT, INVALID_ENDPOINT,
        MISSING_MODEL, INCOMPLETE_CONFIGURATION, BUDGET_EXHAUSTED, MONTHLY_BUDGET_EXHAUSTED, IMAGES_UNSUPPORTED,
    }
}

class ModelCallException(val problem: ModelProblem) : RuntimeException(problem.kind.name)
