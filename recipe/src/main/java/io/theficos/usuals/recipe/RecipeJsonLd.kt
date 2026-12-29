package io.theficos.usuals.recipe

import kotlinx.serialization.json.*

data class RecipeDocument(val title: String?, val ingredients: List<String>, val servings: String?, val instructions: List<String>, val checked: Set<Int> = emptySet(), val sourceIngredientCount: Int = ingredients.size)

/** Reads embedded data only. No scripts execute and no linked context is fetched. */
class RecipeJsonLd {
    fun extract(html: String): RecipeDocument? = extractAll(html).firstOrNull()

    fun extractAll(html: String): List<RecipeDocument> {
        val documents = mutableListOf<RecipeDocument>()
        val seen = mutableSetOf<RecipeDocument>()
        for (script in SCRIPT.findAll(html)) {
            if (!JSON_TYPE.containsMatchIn(script.groupValues[1])) continue
            val data = runCatching { Json.parseToJsonElement(script.groupValues[2].trim().removePrefix("<!--").removeSuffix("-->")) }.getOrNull() ?: continue
            for (node in objects(data)) {
                val types = strings(node["@type"])
                if (types.none { it.substringAfterLast('/').substringAfterLast('#') == "Recipe" }) continue
                val ingredients = ingredients(node["recipeIngredient"] ?: node["ingredients"]).map(HtmlText::clean)
                    .filter { it.isNotBlank() }
                if (ingredients.isEmpty()) continue
                val methods = instructions(node["recipeInstructions"]).map(HtmlText::clean).filter { it.isNotBlank() }
                val document = RecipeDocument(strings(node["name"]).firstOrNull()?.let(HtmlText::clean), ingredients.take(150),
                    strings(node["recipeYield"]).map(HtmlText::clean).distinct().joinToString(", ").ifBlank { null },
                    methods.take(150), sourceIngredientCount = ingredients.size)
                if (seen.add(document.copy(ingredients = ingredients, instructions = methods))) documents += document
                if (documents.size == 12) return documents
            }
        }
        return documents
    }

    private fun objects(value: JsonElement, depth: Int = 0): Sequence<JsonObject> = sequence {
        if (depth > 32) return@sequence
        when (value) {
            is JsonObject -> { yield(value); for (child in value.values) yieldAll(objects(child, depth + 1)) }
            is JsonArray -> for (child in value) yieldAll(objects(child, depth + 1))
            else -> Unit
        }
    }

    private fun strings(value: JsonElement?): List<String> = when (value) {
        is JsonPrimitive -> listOfNotNull(value.contentOrNull)
        is JsonArray -> value.flatMap(::strings)
        is JsonObject -> strings(value["text"] ?: value["value"] ?: value["name"])
        else -> emptyList()
    }

    private fun ingredients(value: JsonElement?): List<String> = when (value) {
        is JsonArray -> value.flatMap(::ingredients)
        is JsonObject -> if (value.containsKey("itemListElement")) ingredients(value["itemListElement"]) else {
            val name = strings(value["name"]).filter(String::isNotBlank).ifEmpty { strings(value["text"]) }
            listOf((strings(value["value"]) + strings(value["unitText"]) + name).joinToString(" "))
        }
        else -> strings(value)
    }

    private fun instructions(value: JsonElement?): List<String> = when (value) {
        is JsonArray -> value.flatMap(::instructions)
        is JsonObject -> instructions(value["itemListElement"] ?: value["steps"] ?: value["text"] ?: value["name"])
        else -> strings(value)
    }

    companion object {
        private val SCRIPT = Regex("<script\\b([^>]*)>([\\s\\S]*?)</script\\s*>", RegexOption.IGNORE_CASE)
        private val JSON_TYPE = Regex("""(?:^|\s)type\s*=\s*(?:['"]application/ld\+json(?:\s*;[^'"]*)?['"]|application/ld\+json(?=\s|$))""", RegexOption.IGNORE_CASE)
    }
}

internal object HtmlText {
    private val script = Regex("<(script|style|noscript)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", RegexOption.IGNORE_CASE)
    private val tags = Regex("<[^>]+>")
    /** The Latin-1 letters in code point order, from À (U+00C0) to ÿ (U+00FF). */
    private val latin = ("Agrave Aacute Acirc Atilde Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc Iuml " +
        "ETH Ntilde Ograve Oacute Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig " +
        "agrave aacute acirc atilde auml aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml " +
        "eth ntilde ograve oacute ocirc otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml")
        .split(' ').mapIndexed { index, name -> name to (0xC0 + index).toChar().toString() }
    private val named = latin.toMap() + mapOf("frac12" to "½", "frac14" to "¼", "frac34" to "¾", "frac13" to "⅓", "frac23" to "⅔",
        "frac18" to "⅛", "frac38" to "⅜", "frac58" to "⅝", "frac78" to "⅞", "amp" to "&", "quot" to "\"", "apos" to "'", "nbsp" to " ", "lt" to "<", "gt" to ">",
        "OElig" to "Œ", "oelig" to "œ", "deg" to "°", "ndash" to "–", "mdash" to "—", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "hellip" to "…")
    private val entities = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[A-Za-z][A-Za-z0-9]*);")
    fun clean(raw: String): String = plain(raw).take(2000)
    private fun plain(raw: String): String = entities.replace(tags.replace(raw, " ")) { match ->
        val key = match.groupValues[1]
        val numeric = when { key.startsWith("#x") -> key.drop(2).toIntOrNull(16); key.startsWith('#') -> key.drop(1).toIntOrNull(); else -> null }
        if (numeric != null && Character.isValidCodePoint(numeric)) String(Character.toChars(numeric))
        else named[key] ?: match.value
    }.replace(Regex("\\s+"), " ").trim()

    fun prose(html: String): String {
        val body = script.replace(html, " ").replace(Regex("<[^>]+>"), "\n")
        return body.lineSequence().map(::plain).filter { it.isNotBlank() }.joinToString("\n")
    }
}
