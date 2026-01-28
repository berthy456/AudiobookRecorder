package com.lali.audiobookrecorder.data.audio.voice.command

import com.lali.audiobookrecorder.domain.model.VoiceCommandType
import timber.log.Timber
import java.util.regex.Pattern

/**
 * Classifie les commandes vocales avec regex françaises précises
 */
class VoiceCommandClassifier {

    companion object {
        // Patterns complets avec variations françaises
        private val REGEX_PATTERNS = mapOf(
            VoiceCommandType.NEW_CHAPTER to listOf(
                // NOUVEAU CHAPITRE
                Pattern.compile(
                    "(nouveau|nouvel|prochain|suivant|crée|créé|créer|faire)\\s+(chapitre|chapi|partie|section)(\\s+(.*))?",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                ),
                Pattern.compile(
                    "(chapitre|chapi)\\s+(suivant|prochain|nouveau)",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                )
            ),

            VoiceCommandType.RESUME_PHRASE to listOf(
                // REPRENDRE À LA PHRASE
                Pattern.compile(
                    "(reprend|recommence|recommencer|retourne|retourner|on reprend|on recommence)(\\s+(à la|à|sur la|depuis la)?\\s*)?(phrase|partie|section|endroit)",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                ),
                Pattern.compile(
                    "phrase\\s+(précédente|dernière|avant)",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                )
            ),

            VoiceCommandType.PAUSE to listOf(
                // PAUSE
                Pattern.compile(
                    "^(pause|arrête|arrêter|stop|halte|attends|attendre|stop$|pause$)",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                ),
                Pattern.compile(
                    "mets?\\s+(en\\s+)?pause",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                )
            ),

            VoiceCommandType.START_RECORDING to listOf(
                // DÉMARRER ENREGISTREMENT
                Pattern.compile(
                    "(démarre|commence|reprends?|continue|on y va|go|allez)(\\s+(l['e]?)?enregistrement)?",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                ),
                Pattern.compile(
                    "(reprends?|continue)\\s+(l['e]?enregistrement|la lecture)",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                )
            ),

            VoiceCommandType.ADD_NOTE to listOf(
                // NOTE
                Pattern.compile(
                    "^(note|marque|marquer|annotation|remarque|signe|point)(\\s+(.*))?",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                ),
                Pattern.compile(
                    "mets?\\s+une\\s+(note|marque|annotation)",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                )
            ),

            VoiceCommandType.LONG_SILENCE to listOf(
                // GROS BLANC
                Pattern.compile(
                    "(gros|long|trop)\\s+(blanc|silence|pause|temps mort)",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                ),
                Pattern.compile(
                    "blanc\\s+(à\\s+)?couper",
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                )
            )
        )

        // Mots-clés pour scoring
        private val KEYWORD_WEIGHTS = mapOf(
            "chapitre" to 1.5f,
            "pause" to 1.5f,
            "reprend" to 1.5f,
            "note" to 1.5f,
            "blanc" to 1.5f,
            "nouveau" to 1.2f,
            "phrase" to 1.2f,
            "enregistrement" to 1.2f,
            "silence" to 1.2f,
            "démarre" to 1.0f,
            "commence" to 1.0f,
            "arrête" to 1.0f,
            "marque" to 1.0f,
            "annotation" to 1.0f
        )
    }

    data class ClassificationResult(
        val type: VoiceCommandType,
        val confidence: Float,
        val rawText: String,
        val matchedPattern: String,
        val parameters: Map<String, String> = emptyMap()
    )

    /**
     * Classifie une commande à partir du texte transcrit
     */
    fun classifyFromText(text: String): ClassificationResult {
        Timber.d("╔═══════════════════════════════════════════")
        Timber.d("║ CLASSIFICATION - Texte: '$text'")

        val normalizedText = normalizeFrenchText(text)
        Timber.d("║ Texte normalisé: '$normalizedText'")

        // Étape 1: Chercher correspondance regex
        val regexResult = classifyWithRegex(normalizedText)

        if (regexResult.type != VoiceCommandType.UNKNOWN && regexResult.confidence >= 0.7f) {
            Timber.d("║ ✅ Regex match: ${regexResult.type.name}")
            Timber.d("║ 📊 Confiance: ${(regexResult.confidence * 100).toInt()}%")
            Timber.d("╚═══════════════════════════════════════════")
            return regexResult
        }

        // Étape 2: Fallback avec scoring pondéré
        val keywordResult = classifyWithKeywordScoring(normalizedText)

        if (keywordResult.confidence >= 0.6f) {
            Timber.d("║ 🔍 Keyword fallback: ${keywordResult.type.name}")
            Timber.d("║ 📊 Confiance: ${(keywordResult.confidence * 100).toInt()}%")
            Timber.d("╚═══════════════════════════════════════════")
            return keywordResult
        }

        // Étape 3: Dernier recours - mots-clés simples
        val simpleResult = classifyWithSimpleKeywords(normalizedText)

        Timber.d("║ ❓ Simple classification: ${simpleResult.type.name}")
        Timber.d("║ 📊 Confiance: ${(simpleResult.confidence * 100).toInt()}%")
        Timber.d("╚═══════════════════════════════════════════")

        return simpleResult
    }

    /**
     * Classification avec regex précises
     */
    private fun classifyWithRegex(text: String): ClassificationResult {
        var bestMatch: Pair<VoiceCommandType, Float>? = null
        var bestPattern = ""
        var parameters = emptyMap<String, String>()

        REGEX_PATTERNS.forEach { (type, patterns) ->
            patterns.forEachIndexed { index, pattern ->
                val matcher = pattern.matcher(text)

                if (matcher.find()) {
                    var confidence = 0.8f // Base pour regex match

                    // Bonus pour match complet
                    if (matcher.matches()) {
                        confidence += 0.15f
                    }

                    // Bonus pour correspondance au début
                    if (matcher.start() == 0) {
                        confidence += 0.05f
                    }

                    // Limiter à 1.0
                    confidence = confidence.coerceAtMost(1.0f)

                    if (bestMatch == null || confidence > bestMatch!!.second) {
                        bestMatch = type to confidence
                        bestPattern = pattern.pattern()

                        // Extraire les paramètres
                        parameters = extractParametersFromRegex(type, text, matcher)

                        Timber.d("║   Pattern $index matché: ${pattern.pattern().take(50)}...")
                    }
                }
            }
        }

        return if (bestMatch != null) {
            ClassificationResult(
                type = bestMatch!!.first,
                confidence = bestMatch!!.second,
                rawText = text,
                matchedPattern = bestPattern,
                parameters = parameters
            )
        } else {
            ClassificationResult(
                type = VoiceCommandType.UNKNOWN,
                confidence = 0.0f,
                rawText = text,
                matchedPattern = "none"
            )
        }
    }

    /**
     * Classification avec scoring pondéré
     */
    private fun classifyWithKeywordScoring(text: String): ClassificationResult {
        val words = text.split("\\s+".toRegex())

        val scores = mutableMapOf<VoiceCommandType, Float>()

        // Initialiser les scores
        VoiceCommandType.values().forEach { type ->
            scores[type] = 0.0f
        }

        // Calculer les scores pour chaque mot
        words.forEach { word ->
            val lowerWord = word.lowercase()

            // Appliquer les poids des mots-clés
            KEYWORD_WEIGHTS.forEach { (keyword, weight) ->
                if (lowerWord.contains(keyword)) {
                    // Trouver à quel type ce mot-clé appartient
                    val matchingTypes = findTypesForKeyword(keyword)
                    matchingTypes.forEach { type ->
                        scores[type] = scores[type]!! + weight

                        // Bonus pour correspondance exacte
                        if (lowerWord == keyword) {
                            scores[type] = scores[type]!! + 0.5f
                        }
                    }
                }
            }
        }

        // Trouver le meilleur score
        val bestEntry = scores.maxByOrNull { it.value }

        return if (bestEntry != null && bestEntry.value > 0) {
            // Normaliser la confiance
            val maxPossibleScore = words.size * 2.0f
            val confidence = (bestEntry.value / maxPossibleScore).coerceIn(0f, 1f)

            ClassificationResult(
                type = bestEntry.key,
                confidence = confidence,
                rawText = text,
                matchedPattern = "keyword_scoring",
                parameters = extractParametersFromKeywords(text, bestEntry.key)
            )
        } else {
            ClassificationResult(
                type = VoiceCommandType.UNKNOWN,
                confidence = 0.0f,
                rawText = text,
                matchedPattern = "none"
            )
        }
    }

    /**
     * Classification simple avec mots-clés
     */
    private fun classifyWithSimpleKeywords(text: String): ClassificationResult {
        val lowerText = text.lowercase()

        return when {
            containsAny(lowerText, listOf("chapitre", "chapi", "partie")) ->
                ClassificationResult(
                    type = VoiceCommandType.NEW_CHAPTER,
                    confidence = 0.6f,
                    rawText = text,
                    matchedPattern = "simple_chapter",
                    parameters = extractTitleFromText(text, "chapitre")
                )

            containsAny(lowerText, listOf("reprend", "recommence", "phrase", "retourne")) ->
                ClassificationResult(
                    type = VoiceCommandType.RESUME_PHRASE,
                    confidence = 0.6f,
                    rawText = text,
                    matchedPattern = "simple_resume",
                    parameters = emptyMap()
                )

            containsAny(lowerText, listOf("pause", "arrête", "stop", "attends")) ->
                ClassificationResult(
                    type = VoiceCommandType.PAUSE,
                    confidence = 0.7f,
                    rawText = text,
                    matchedPattern = "simple_pause",
                    parameters = emptyMap()
                )

            containsAny(lowerText, listOf("démarre", "commence", "enregistrement", "continue")) ->
                ClassificationResult(
                    type = VoiceCommandType.START_RECORDING,
                    confidence = 0.6f,
                    rawText = text,
                    matchedPattern = "simple_start",
                    parameters = emptyMap()
                )

            containsAny(lowerText, listOf("note", "marque", "annotation")) ->
                ClassificationResult(
                    type = VoiceCommandType.ADD_NOTE,
                    confidence = 0.7f,
                    rawText = text,
                    matchedPattern = "simple_note",
                    parameters = emptyMap()
                )

            containsAny(lowerText, listOf("blanc", "silence", "temps mort")) ->
                ClassificationResult(
                    type = VoiceCommandType.LONG_SILENCE,
                    confidence = 0.6f,
                    rawText = text,
                    matchedPattern = "simple_silence",
                    parameters = emptyMap()
                )

            else -> ClassificationResult(
                type = VoiceCommandType.UNKNOWN,
                confidence = 0.0f,
                rawText = text,
                matchedPattern = "none"
            )
        }
    }

    /**
     * Utilitaires
     */
    private fun normalizeFrenchText(text: String): String {
        return text
            .lowercase()
            .replace("['\"]".toRegex(), " ") // Apostrophes
            .replace("à", "a") // Normaliser accents
            .replace("â", "a")
            .replace("ä", "a")
            .replace("é", "e")
            .replace("è", "e")
            .replace("ê", "e")
            .replace("ë", "e")
            .replace("î", "i")
            .replace("ï", "i")
            .replace("ô", "o")
            .replace("ö", "o")
            .replace("ù", "u")
            .replace("û", "u")
            .replace("ü", "u")
            .replace("ç", "c")
            .replace("[^a-z\\s]".toRegex(), " ") // Garde lettres et espaces
            .replace("\\s+".toRegex(), " ") // Espaces multiples
            .trim()
    }

    private fun extractParametersFromRegex(
        type: VoiceCommandType,
        text: String,
        matcher: java.util.regex.Matcher
    ): Map<String, String> {
        return when (type) {
            VoiceCommandType.NEW_CHAPTER -> {
                // Chercher un titre après "chapitre"
                val title = extractTitleAfterKeyword(text, listOf("chapitre", "chapi", "partie"))
                mapOf("title" to title.ifEmpty { "Titre_Test" })
            }
            else -> emptyMap()
        }
    }

    private fun extractParametersFromKeywords(text: String, type: VoiceCommandType): Map<String, String> {
        return when (type) {
            VoiceCommandType.NEW_CHAPTER -> {
                val title = extractTitleAfterKeyword(text, listOf("chapitre", "chapi"))
                mapOf("title" to title.ifEmpty { "Titre_Test" })
            }
            else -> emptyMap()
        }
    }

    private fun extractTitleFromText(text: String, afterKeyword: String): Map<String, String> {
        val title = extractTitleAfterKeyword(text, listOf(afterKeyword))
        return mapOf("title" to title.ifEmpty { "Titre_Test" })
    }

    private fun extractTitleAfterKeyword(text: String, keywords: List<String>): String {
        val lowerText = text.lowercase()

        for (keyword in keywords) {
            val index = lowerText.indexOf(keyword)
            if (index >= 0) {
                val start = index + keyword.length
                if (start < text.length) {
                    return text.substring(start).trim()
                        .replace("\\s+".toRegex(), " ")
                        .takeIf { it.isNotBlank() }
                        ?.let {
                            // Capitaliser première lettre
                            it.replaceFirstChar { char -> char.uppercase() }
                        }
                        ?: ""
                }
            }
        }

        return ""
    }

    private fun findTypesForKeyword(keyword: String): List<VoiceCommandType> {
        return when (keyword) {
            "chapitre", "nouveau" -> listOf(VoiceCommandType.NEW_CHAPTER)
            "reprend", "phrase" -> listOf(VoiceCommandType.RESUME_PHRASE)
            "pause", "arrête" -> listOf(VoiceCommandType.PAUSE)
            "démarre", "enregistrement" -> listOf(VoiceCommandType.START_RECORDING)
            "note", "marque" -> listOf(VoiceCommandType.ADD_NOTE)
            "blanc", "silence" -> listOf(VoiceCommandType.LONG_SILENCE)
            else -> emptyList()
        }
    }

    private fun containsAny(text: String, keywords: List<String>): Boolean {
        return keywords.any { text.contains(it, ignoreCase = true) }
    }
}