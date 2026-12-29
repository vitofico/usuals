package io.theficos.usuals.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.theficos.usuals.R
import io.theficos.usuals.llm.ModelProblem

@Composable
internal fun modelProblemText(problem: ModelProblem): String = stringResource(
    when (problem.kind) {
        ModelProblem.Kind.BUDGET_EXHAUSTED -> R.string.model_problem_budget
        ModelProblem.Kind.MONTHLY_BUDGET_EXHAUSTED -> R.string.model_problem_monthly_budget
        ModelProblem.Kind.UNREACHABLE -> R.string.model_problem_unreachable
        ModelProblem.Kind.TIMEOUT -> R.string.model_problem_timeout
        ModelProblem.Kind.KEY_REJECTED -> R.string.model_problem_key_rejected
        ModelProblem.Kind.NOT_FOUND -> R.string.model_problem_not_found
        ModelProblem.Kind.RATE_LIMITED -> R.string.model_problem_rate_limited
        ModelProblem.Kind.HTTP_ERROR -> if (problem.httpCode == null) R.string.model_problem_failed else R.string.model_problem_http
        ModelProblem.Kind.EMPTY_REPLY -> R.string.model_problem_empty
        ModelProblem.Kind.NOT_JSON -> R.string.model_problem_json
        ModelProblem.Kind.ANSWER_CUT -> R.string.model_problem_cut
        ModelProblem.Kind.UNSUPPORTED_PROVIDER -> R.string.model_problem_unsupported
        ModelProblem.Kind.MISSING_ENDPOINT -> R.string.model_problem_endpoint
        ModelProblem.Kind.INVALID_ENDPOINT -> R.string.model_problem_endpoint_scheme
        ModelProblem.Kind.MISSING_MODEL -> R.string.model_problem_model
        ModelProblem.Kind.INCOMPLETE_CONFIGURATION -> R.string.model_problem_configuration
        ModelProblem.Kind.IMAGES_UNSUPPORTED -> R.string.recipe_no_images
    },
    problem.httpCode ?: 0,
)
