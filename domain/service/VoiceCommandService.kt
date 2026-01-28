package com.lali.audiobookrecorder.domain.service

import android.content.Context
import androidx.core.app.NotificationCompat
import com.lali.audiobookrecorder.R
import com.lali.audiobookrecorder.data.audio.voice.command.VoiceCommandClassifier
import com.lali.audiobookrecorder.domain.model.AudioSegment
import com.lali.audiobookrecorder.domain.model.VoiceCommand
import com.lali.audiobookrecorder.domain.model.VoiceCommandType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class VoiceCommandService @Inject constructor(
    private val context: Context,
    private val classifier: VoiceCommandClassifier
) {

    private val scope = CoroutineScope(Dispatchers.IO + Job())

    // Flow d'événements
    private val _commandEvents = MutableSharedFlow<CommandEvent>()
    val commandEvents: SharedFlow<CommandEvent> = _commandEvents.asSharedFlow()

    private val _uiEvents = MutableSharedFlow<UIEvent>()
    val uiEvents: SharedFlow<UIEvent> = _uiEvents.asSharedFlow()

    // Stockage temporaire pour RESUME_PHRASE
    private val pendingResumePhrases = mutableListOf<VoiceCommand>()

    sealed class CommandEvent {
        data class CommandProcessed(
            val command: VoiceCommand,
            val action: String,
            val success: Boolean
        ) : CommandEvent()

        data class CommandStoredForPostProcessing(
            val command: VoiceCommand,
            val reason: String
        ) : CommandEvent()
    }

    sealed class UIEvent {
        data class ShowCommandOverlay(
            val type: VoiceCommandType,
            val title: String,
            val message: String,
            val durationMs: Long = 2000
        ) : UIEvent()

        data class ShowToast(
            val message: String,
            val duration: ToastDuration = ToastDuration.SHORT
        ) : UIEvent()

        enum class ToastDuration { SHORT, LONG }
    }

    companion object {
        private const val TEST_TITLE_PREFIX = "Chapitre_"
        private val commandCounter = AtomicInt(1)
    }

    /**
     * Point d'entrée principal - Appelé par HybridAudioRecorder
     */
    fun processVoiceCommand(
        audioSegment: AudioSegment,
        keywordTimestamp: Long
    ) {
        scope.launch {
            try {
                Timber.i("🎤 Traitement commande vocale démarré")
                Timber.i("   📊 Segment audio: ${audioSegment.durationMs}ms")
                Timber.i("   ⏱️  Timestamp: $keywordTimestamp")

                // 1. Simuler STT (MVP - remplacé par Vosk plus tard)
                val transcribedText = simulateSTT(audioSegment)
                Timber.i("   📝 Texte simulé: '$transcribedText'")

                // 2. Classifier la commande
                val classification = classifier.classifyFromText(transcribedText)
                Timber.i("   🏷️  Type détecté: ${classification.type.name}")
                Timber.i("   📈 Confiance: ${(classification.confidence * 100).toInt()}%")

                // 3. Créer l'objet VoiceCommand
                val voiceCommand = VoiceCommand(
                    type = classification.type,
                    audioSegment = audioSegment,
                    parameters = classification.parameters,
                    confidence = classification.confidence,
                    rawText = transcribedText,
                    keywordTimestamp = keywordTimestamp
                )

                // 4. Afficher overlay UI
                showCommandOverlay(voiceCommand)

                // 5. Exécuter ou stocker la commande
                if (shouldExecuteImmediately(voiceCommand.type)) {
                    executeCommandImmediately(voiceCommand)
                } else {
                    storeForPostProcessing(voiceCommand)
                }

            } catch (e: Exception) {
                Timber.e(e, "❌ Erreur lors du traitement de la commande")
                showErrorOverlay("Erreur: ${e.message}")
            }
        }
    }

    /**
     * Simulation STT pour MVP
     */
    private fun simulateSTT(audioSegment: AudioSegment): String {
        // MVP: Retourne des commandes test basées sur des règles simples
        // Pour tester chaque type de commande

        // Simuler différentes commandes pour les tests
        val testCommands = listOf(
            "nouveau chapitre introduction",
            "pause",
            "démarre l'enregistrement",
            "note",
            "gros blanc",
            "on reprend à la phrase",
            "crée chapitre partie 1",
            "arrête",
            "marque",
            "reprends à la phrase précédente"
        )

        // Utiliser le hash du segment pour une "pseudo-aléatoire" déterministe
        val hash = audioSegment.audioData.contentHashCode()
        val index = abs(hash) % testCommands.size

        return testCommands[index]
    }

    /**
     * Détermine si exécution immédiate
     */
    private fun shouldExecuteImmediately(type: VoiceCommandType): Boolean {
        return when (type) {
            VoiceCommandType.RESUME_PHRASE -> false // Post-traitement seulement
            else -> true
        }
    }

    /**
     * Affiche l'overlay de commande détectée
     */
    private suspend fun showCommandOverlay(command: VoiceCommand) {
        val (title, message) = getCommandDisplayInfo(command)

        _uiEvents.emit(
            UIEvent.ShowCommandOverlay(
                type = command.type,
                title = title,
                message = message
            )
        )

        // Afficher aussi un toast
        _uiEvents.emit(
            UIEvent.ShowToast(
                message = "Commande détectée: $title",
                duration = UIEvent.ToastDuration.SHORT
            )
        )
    }

    /**
     * Exécute une commande immédiatement
     */
    private suspend fun executeCommandImmediately(command: VoiceCommand) {
        Timber.i("▶️ Exécution commande: ${command.type.name}")

        when (command.type) {
            VoiceCommandType.NEW_CHAPTER -> executeNewChapter(command)
            VoiceCommandType.PAUSE -> executePause(command)
            VoiceCommandType.START_RECORDING -> executeStartRecording(command)
            VoiceCommandType.ADD_NOTE -> executeAddNote(command)
            VoiceCommandType.LONG_SILENCE -> executeLongSilence(command)
            else -> {
                Timber.w("⚠️ Type de commande non géré: ${command.type}")
            }
        }

        // Émettre l'événement de traitement
        _commandEvents.emit(
            CommandEvent.CommandProcessed(
                command = command,
                action = command.type.name,
                success = true
            )
        )

        // Afficher confirmation
        showSuccessToast(command)
    }

    /**
     * Stocke pour post-traitement (RESUME_PHRASE)
     */
    private suspend fun storeForPostProcessing(command: VoiceCommand) {
        Timber.i("💾 Stockage pour post-traitement: ${command.type.name}")

        pendingResumePhrases.add(command)

        _commandEvents.emit(
            CommandEvent.CommandStoredForPostProcessing(
                command = command,
                reason = "Commande nécessitant post-traitement"
            )
        )

        // Afficher message spécifique
        _uiEvents.emit(
            UIEvent.ShowToast(
                message = "Marquage pour reprise à la phrase (post-traitement)",
                duration = UIEvent.ToastDuration.LONG
            )
        )
    }

    /**
     * Exécution: NOUVEAU CHAPITRE
     */
    private suspend fun executeNewChapter(command: VoiceCommand) {
        // Récupérer le titre
        val title = command.parameters["title"] ?: generateTestTitle()

        Timber.i("📖 Création nouveau chapitre: '$title'")

        // TODO: Phase 2 - Créer réellement le chapitre dans la DB
        // Pour MVP: Simuler la création

        // Créer un fichier MP3 de test
        createTestChapterFile(title)

        // Afficher notification
        showNotification(
            title = "Nouveau chapitre créé",
            message = "'$title' prêt pour enregistrement"
        )
    }

    /**
     * Exécution: PAUSE
     */
    private suspend fun executePause(command: VoiceCommand) {
        Timber.i("⏸️  Mise en pause de l'enregistrement")

        // TODO: Phase 2 - Appeler réellement pause() sur HybridAudioRecorder
        // Pour MVP: Simuler

        showNotification(
            title = "Enregistrement en pause",
            message = "Prêt à reprendre"
        )
    }

    /**
     * Exécution: DÉMARRER ENREGISTREMENT
     */
    private suspend fun executeStartRecording(command: VoiceCommand) {
        Timber.i("▶️  Démarrage/reprise de l'enregistrement")

        // TODO: Phase 2 - Appeler start()/resume() sur HybridAudioRecorder
        // Pour MVP: Simuler

        showNotification(
            title = "Enregistrement en cours",
            message = "Prêt à recevoir les commandes"
        )
    }

    /**
     * Exécution: AJOUTER NOTE
     */
    private suspend fun executeAddNote(command: VoiceCommand) {
        Timber.i("📝 Ajout d'une note vocale")

        // TODO: Phase 2 - Créer marker dans la DB
        // Pour MVP: Simuler

        val timestamp = SimpleDateFormat("HH:mm:ss", Locale.FRANCE)
            .format(Date(command.timestamp))

        showNotification(
            title = "Note vocale ajoutée",
            message = "À $timestamp - ${command.rawText?.take(30)}..."
        )
    }

    /**
     * Exécution: GROS BLANC
     */
    private suspend fun executeLongSilence(command: VoiceCommand) {
        Timber.i("🔇 Détection de long silence")

        // TODO: Phase 2 - Analyser réellement l'audio avec SilenceDetector
        // Pour MVP: Simuler

        showNotification(
            title = "Long silence détecté",
            message = "Marqué pour suppression automatique"
        )
    }

    /**
     * Utilitaires
     */
    private fun getCommandDisplayInfo(command: VoiceCommand): Pair<String, String> {
        return when (command.type) {
            VoiceCommandType.NEW_CHAPTER -> {
                val title = command.parameters["title"] ?: "Sans titre"
                "Nouveau chapitre" to "« $title »"
            }
            VoiceCommandType.RESUME_PHRASE ->
                "Reprise marquée" to "Traitement après enregistrement"

            VoiceCommandType.PAUSE ->
                "Pause" to "Enregistrement suspendu"

            VoiceCommandType.START_RECORDING ->
                "Enregistrement" to "Démarrage/reprise"

            VoiceCommandType.ADD_NOTE ->
                "Note" to "Annotation vocale ajoutée"

            VoiceCommandType.LONG_SILENCE ->
                "Silence" to "Détection de blanc à couper"

            else -> "Commande" to "Type inconnu"
        }
    }

    private suspend fun showSuccessToast(command: VoiceCommand) {
        val message = when (command.type) {
            VoiceCommandType.NEW_CHAPTER -> "Chapitre créé avec succès"
            VoiceCommandType.PAUSE -> "Pause activée"
            VoiceCommandType.START_RECORDING -> "Enregistrement démarré"
            VoiceCommandType.ADD_NOTE -> "Note ajoutée"
            VoiceCommandType.LONG_SILENCE -> "Silence marqué pour suppression"
            else -> "Commande exécutée"
        }

        _uiEvents.emit(
            UIEvent.ShowToast(
                message = message,
                duration = UIEvent.ToastDuration.SHORT
            )
        )
    }

    private suspend fun showErrorOverlay(error: String) {
        _uiEvents.emit(
            UIEvent.ShowCommandOverlay(
                type = VoiceCommandType.UNKNOWN,
                title = "Erreur",
                message = error,
                durationMs = 3000
            )
        )
    }

    private fun generateTestTitle(): String {
        val count = commandCounter.getAndIncrement()
        return "${TEST_TITLE_PREFIX}${count}_${SimpleDateFormat("HHmmss", Locale.FRANCE).format(Date())}"
    }

    private fun createTestChapterFile(title: String) {
        scope.launch {
            try {
                // Créer un dossier pour les chapitres test
                val chaptersDir = File(context.filesDir, "test_chapters")
                if (!chaptersDir.exists()) {
                    chaptersDir.mkdirs()
                }

                // Créer un fichier vide pour simuler
                val safeTitle = title.replace("[^a-zA-Z0-9_\\-]".toRegex(), "_")
                val testFile = File(chaptersDir, "${safeTitle}.txt")
                testFile.writeText("Fichier de test pour: $title\nCree le: ${Date()}")

                Timber.i("📁 Fichier test créé: ${testFile.absolutePath}")

            } catch (e: Exception) {
                Timber.e(e, "Erreur création fichier test")
            }
        }
    }

    private fun showNotification(title: String, message: String) {
        scope.launch {
            try {
                val notificationId = System.currentTimeMillis().toInt()

                val notification = NotificationCompat.Builder(context, "voice_commands")
                    .setContentTitle(title)
                    .setContentText(message)
                    .setSmallIcon(R.drawable.ic_mic)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setAutoCancel(true)
                    .build()

                // TODO: Utiliser NotificationManager
                // notificationManager.notify(notificationId, notification)

                Timber.i("📢 Notification: $title - $message")

            } catch (e: Exception) {
                Timber.e(e, "Erreur affichage notification")
            }
        }
    }

    /**
     * Récupérer les commandes en attente de post-traitement
     */
    fun getPendingCommands(): List<VoiceCommand> {
        return pendingResumePhrases.toList()
    }

    /**
     * Nettoyer les commandes traitées
     */
    fun clearProcessedCommands() {
        pendingResumePhrases.clear()
        Timber.i("🧹 Commandes en attente nettoyées")
    }
}

// Atomic counter pour les tests
private class AtomicInt(private var value: Int) {
    fun getAndIncrement(): Int {
        synchronized(this) {
            return value++
        }
    }
}