package bot.openbot.nativeapp.protocol

/** Reasoning / thinking control backed by either provider effort levels or ACP/Antigravity model variants. */
sealed interface ReasoningControl {
    data class Effort(val levels: List<String>, val current: String?) : ReasoningControl
    data class Variant(val variants: List<ModelVariant>, val current: String?) : ReasoningControl
}

/**
 * Filtered view of `/api/instances` for the active model picker.
 *
 * Only installed, configured, authenticated, and available engines with at least one usable model appear in [ready].
 * Uninstalled or unconfigured engines belong in Settings -> Providers, not the active model picker.
 * If the bot's currently selected engine is temporarily unavailable or has a problem, [selectedIssue] surfaces that
 * status without polluting the active model list with catalog entries.
 */
data class FilteredModelCatalog(
    val ready: List<Instance>,
    val selectedIssue: Instance? = null,
    val totalReturned: Int = 0,
)

object ModelCatalog {
    // Match server/turn-route.ts. Never cross providers to satisfy a speed preference.
    private val fast = Regex("""(^|[-_/. ])(haiku|flash|mini|nano|lite|small|fast|instant|spark|turbo|air)(?=$|[-_/. \d])""", RegexOption.IGNORE_CASE)
    fun isFast(selection: ModelSelection) = fast.containsMatchIn(selection.model.orEmpty()) ||
        fast.containsMatchIn(selection.variant.orEmpty())

    private val fastRank = listOf("flash", "mini", "haiku", "lite", "nano", "turbo", "instant", "fast", "spark", "air", "small")

    /** Deterministic fast-candidate order: closest family to [currentId] first, then fastest-sounding, then shortest. */
    fun rankFast(candidates: List<ModelOption>, currentId: String?): List<ModelOption> {
        fun family(id: String) = id.lowercase().split(Regex("[-_/. ]")).filter { it.isNotEmpty() }
        val cur = family(currentId.orEmpty())
        fun shared(id: String): Int {
            val parts = family(id); var n = 0
            while (n < minOf(cur.size, parts.size) && cur[n] == parts[n]) n++
            return n
        }
        fun rank(id: String): Int {
            val lower = id.lowercase()
            return fastRank.indexOfFirst { token -> Regex("(^|[-_/. ])" + token + "(?=$|[-_/. \\d])").containsMatchIn(lower) }
                .let { if (it < 0) fastRank.size else it }
        }
        return candidates.sortedWith(compareByDescending<ModelOption> { shared(it.id) }
            .thenBy { rank(it.id) }.thenBy { it.id.length }.thenBy { it.id })
    }

    fun toggleFast(instance: Instance, current: ModelSelection, session: List<ModelVariant>? = null): ModelSelection? {
        val model = instance.usableModels.find { it.id == (current.model ?: instance.defaultModel) }
            ?: if (current.model == null && instance.usableModels.map { it.provider }.distinct().size == 1)
                return rankFast(instance.usableModels.filter { !it.custom && fast.containsMatchIn(it.id) }, instance.defaultModel)
                    .firstOrNull()?.let { selectModel(current, instance, it) }
            else return null
        val variants = session?.ifEmpty { null } ?: model.variants
        val wantFast = !isFast(current.copy(model = model.id))
        if (!fast.containsMatchIn(model.id)) {
            if (!wantFast) return current.copy(variant = null, effort = current.effort?.takeIf { it in model.efforts || instance.efforts.contains(it) })
            variants.firstOrNull { fast.containsMatchIn(it.id) == wantFast }?.let {
                return current.copy(variant = it.id, effort = null)
            }
        }
        val candidates = instance.usableModels.filter {
            !it.custom && it.provider == model.provider && fast.containsMatchIn(it.id) == wantFast
        }
        val next = if (wantFast) rankFast(candidates, model.id).firstOrNull() else
            candidates.find { it.id == instance.defaultModel } ?: candidates.singleOrNull()
        if (next == null) return null
        // selectModel drops an effort the target does not support.
        return selectModel(current.copy(variant = null), instance, next)
    }

    /** Why Fast model cannot toggle here, in plain words; null when it can. */
    fun fastDisabledReason(instance: Instance?, current: ModelSelection, session: List<ModelVariant>? = null): String? {
        if (instance == null) return "Pick a provider model first"
        if (toggleFast(instance, current, session) != null) return null
        val model = instance.usableModels.find { it.id == (current.model ?: instance.defaultModel) }
            ?: return "Current model isn't in this provider's list; refresh models"
        if (model.custom) return "Custom models have no fast alternative"
        val fastNow = isFast(current.copy(model = model.id))
        return if (fastNow) "No standard model from ${model.provider ?: instance.name} to switch back to"
        else "No fast model from ${model.provider ?: instance.name}"
    }

    private val EFFORT_LABELS = mapOf(
        "none" to "Off",
        "min" to "Min",
        "minimal" to "Min",
        "low" to "Low",
        "medium" to "Med",
        "med" to "Med",
        "high" to "High",
        "xhigh" to "XHigh",
        "max" to "Max",
        "ultra" to "Ultra",
    )

    /** True when this engine is installed, configured, authenticated, available, and exposes usable models. */
    fun isInstalledAndReady(instance: Instance): Boolean {
        if (instance.unknownDriver || instance.found) return false
        if (!instance.available) return false
        if (instance.authenticated == false && !instance.freeFallback && instance.models.none { it.custom }) return false
        return instance.usableModels.isNotEmpty()
    }

    /** Search: providers matching the query first (all their models), then model matches elsewhere. */
    fun search(ready: List<Instance>, query: String): List<Instance> {
        val q = query.trim(); if (q.isEmpty()) return ready
        fun providerMatches(inst: Instance) = inst.name.contains(q, true) || inst.kind.contains(q, true) ||
            inst.providerId?.contains(q, true) == true
        val matching = ready.filter(::providerMatches)
        val rest = ready.filterNot(::providerMatches).mapNotNull { inst ->
            val models = inst.models.filter { it.label.contains(q, true) || it.id.contains(q, true) || it.provider?.contains(q, true) == true }
            if (models.isEmpty()) null else inst.copy(models = models)
        }
        return matching + rest
    }

    /** Filters `/api/instances` to installed & ready engines, plus optional status for a currently-selected engine with an issue. */
    fun filter(instances: List<Instance>, selectedInstanceId: String? = null): FilteredModelCatalog {
        val ready = instances
            .filter(::isInstalledAndReady)
            .map { it.copy(models = it.usableModels) }
        val selectedIssue = selectedInstanceId?.let { selId ->
            if (ready.any { it.id == selId }) null
            else instances.firstOrNull { it.id == selId && !it.unknownDriver && !it.found }
        }
        return FilteredModelCatalog(ready = ready, selectedIssue = selectedIssue, totalReturned = instances.size)
    }

    /**
     * Resolves the reasoning control for [modelId] on [instance], matching `src/components/model-picker-reasoning.ts`.
     * Supports both effort-based engines (Codex, Claude, Grok, etc.) and variant-based engines (Antigravity / ACP).
     */
    fun reasoningFor(
        instance: Instance?,
        modelId: String?,
        selection: ModelSelection,
        sessionVariants: List<ModelVariant>? = null,
    ): ReasoningControl? {
        if (instance == null || modelId == null) return null
        val option = instance.models.firstOrNull { it.id == modelId }
        val variants = sessionVariants?.takeIf { it.isNotEmpty() } ?: option?.variants.orEmpty()
        if (instance.modelVariants || variants.isNotEmpty()) {
            if (variants.isNotEmpty() || selection.variant != null) {
                return ReasoningControl.Variant(variants, selection.variant)
            }
            return null
        }
        val efforts = if (instance.effortByModel) {
            option?.efforts.orEmpty()
        } else {
            option?.efforts?.ifEmpty { null } ?: instance.efforts
        }
        if (efforts.isNotEmpty()) {
            return ReasoningControl.Effort(efforts, selection.effort)
        }
        return null
    }

    /** Builds the next [ModelSelection] when switching to [option] on [instance], preserving compatible reasoning. */
    fun selectModel(
        current: ModelSelection,
        instance: Instance,
        option: ModelOption,
        sessionVariants: List<ModelVariant>? = null,
    ): ModelSelection {
        val variants = sessionVariants?.takeIf { it.isNotEmpty() } ?: option.variants
        if (instance.modelVariants || variants.isNotEmpty()) {
            val keepVariant = current.variant?.takeIf { id -> variants.any { it.id == id } }
            return ModelSelection(instanceId = instance.id, model = option.id, effort = null, variant = keepVariant)
        }
        val efforts = if (instance.effortByModel) option.efforts else option.efforts.ifEmpty { instance.efforts }
        val keepEffort = current.effort?.takeIf { it in efforts }
        return ModelSelection(instanceId = instance.id, model = option.id, effort = keepEffort, variant = null)
    }

    /** Compact label for an effort level or variant id (e.g. `medium` -> `Med`, `xhigh` -> `XHigh`). */
    fun shortReasoningLabel(levelOrId: String?, variants: List<ModelVariant> = emptyList()): String? {
        if (levelOrId.isNullOrBlank()) return null
        variants.firstOrNull { it.id == levelOrId }?.let { v ->
            return EFFORT_LABELS[v.id.lowercase()] ?: EFFORT_LABELS[v.label.lowercase()] ?: v.label
        }
        return EFFORT_LABELS[levelOrId.lowercase()] ?: levelOrId.replaceFirstChar { it.uppercase() }
    }

    /** Human-readable status reason for an unavailable or warning-state engine. */
    fun issueSummary(instance: Instance): String {
        instance.aiTestError?.takeIf { it.isNotBlank() }?.let { return it }
        instance.modelsProblem?.takeIf { it.isNotBlank() }?.let { return it }
        instance.warningMessage?.takeIf { it.isNotBlank() }?.let { return it }
        instance.reason?.takeIf { it.isNotBlank() }?.let { return it }
        if (instance.authenticated == false) return "Sign in required on the computer"
        if (!instance.available) return "Provider unavailable"
        if (instance.usableModels.isEmpty()) return "No available models"
        return "Check provider settings"
    }
}
