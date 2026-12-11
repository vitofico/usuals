package io.theficos.usuals.smart

import java.io.File
import kotlinx.serialization.json.*

object AutocompleteReplayCli {
    @JvmStatic fun main(args: Array<String>) {
        require(args.size == 1) { "Usage: autocompleteReplay <shopping-archive.json>" }
        val history = historyFromArchive(Json.parseToJsonElement(File(args.single()).readText()).jsonObject)
        val report = AutocompleteReplay().evaluate(history)
        println("prefixReplay=true observedAcceptance=false current=${report.current} distinctShops=${report.distinctShops} rankingChanged=false")
    }
}
