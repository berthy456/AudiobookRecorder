package com.lali.audiobookrecorder.features.recording.ui

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.lali.audiobookrecorder.domain.model.VoiceCommandType
import com.lali.audiobookrecorder.domain.service.VoiceCommandService
import com.lali.audiobookrecorder.features.recording.ui.components.VUMeter
import com.lali.audiobookrecorder.features.recording.ui.viewmodel.RecordingViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalAnimationApi::class)
@Composable
fun RecordingScreen(
    viewModel: RecordingViewModel = hiltViewModel(),
    voiceCommandService: VoiceCommandService = hiltViewModel()
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // États pour l'overlay de commande
    var showCommandOverlay by remember { mutableStateOf(false) }
    var currentCommandType by remember { mutableStateOf<VoiceCommandType?>(null) }
    var commandTitle by remember { mutableStateOf("") }
    var commandMessage by remember { mutableStateOf("") }
    var overlayProgress by remember { mutableFloatStateOf(1f) }

    // Observateur des événements de commandes vocales
    LaunchedEffect(voiceCommandService) {
        voiceCommandService.uiEvents.collect { event ->
            when (event) {
                is VoiceCommandService.UIEvent.ShowCommandOverlay -> {
                    // Mettre à jour l'état de l'overlay
                    currentCommandType = event.type
                    commandTitle = event.title
                    commandMessage = event.message
                    showCommandOverlay = true
                    overlayProgress = 1f

                    // Lancer l'animation de progression
                    coroutineScope.launch {
                        val duration = event.durationMs
                        val frameDuration = 16L // ~60 FPS
                        val totalFrames = duration / frameDuration

                        for (frame in totalFrames downTo 0) {
                            overlayProgress = frame.toFloat() / totalFrames.toFloat()
                            delay(frameDuration)
                        }

                        // Cacher l'overlay après la durée
                        showCommandOverlay = false
                        currentCommandType = null
                    }
                }

                is VoiceCommandService.UIEvent.ShowToast -> {
                    // Afficher un toast Android standard
                    val toastLength = when (event.duration) {
                        VoiceCommandService.UIEvent.ToastDuration.SHORT -> Toast.LENGTH_SHORT
                        VoiceCommandService.UIEvent.ToastDuration.LONG -> Toast.LENGTH_LONG
                    }

                    Toast.makeText(context, event.message, toastLength).show()
                }
            }
        }
    }

    // Observateur des événements de commandes traitées
    LaunchedEffect(voiceCommandService) {
        voiceCommandService.commandEvents.collect { event ->
            when (event) {
                is VoiceCommandService.CommandEvent.CommandProcessed -> {
                    if (event.success) {
                        // Afficher confirmation supplémentaire
                        val confirmation = when (event.command.type) {
                            VoiceCommandType.NEW_CHAPTER -> "Chapitre enregistré"
                            VoiceCommandType.PAUSE -> "Pause activée"
                            VoiceCommandType.START_RECORDING -> "Enregistrement repris"
                            VoiceCommandType.ADD_NOTE -> "Note sauvegardée"
                            VoiceCommandType.LONG_SILENCE -> "Silence marqué"
                            else -> "Commande exécutée"
                        }

                        Toast.makeText(context, confirmation, Toast.LENGTH_SHORT).show()
                    }
                }

                is VoiceCommandService.CommandEvent.CommandStoredForPostProcessing -> {
                    // Afficher info stockage post-traitement
                    Toast.makeText(
                        context,
                        "Marqué pour traitement ultérieur",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    // UI principale
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Contenu principal
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Titre
            Text(
                text = "Enregistrement Audiobook",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 32.dp)
            )

            // VU Meter
            VUMeter(
                audioLevel = viewModel.audioLevel,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .padding(vertical = 16.dp)
            )

            // Indicateur d'état
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "État: ${if (viewModel.isRecording) "Enregistrement" else "Pause"}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "Durée: ${viewModel.formattedDuration}",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }

            // Boutons de contrôle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 32.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                // Bouton Pause/Reprendre
                FloatingActionButton(
                    onClick = {
                        if (viewModel.isRecording) {
                            viewModel.pauseRecording()
                            Toast.makeText(context, "Enregistrement mis en pause", Toast.LENGTH_SHORT).show()
                        } else {
                            viewModel.resumeRecording()
                            Toast.makeText(context, "Enregistrement repris", Toast.LENGTH_SHORT).show()
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) {
                    Icon(
                        imageVector = if (viewModel.isRecording) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (viewModel.isRecording) "Pause" else "Reprendre"
                    )
                }

                // Bouton Arrêter
                FloatingActionButton(
                    onClick = {
                        viewModel.stopRecording()
                        Toast.makeText(context, "Enregistrement arrêté", Toast.LENGTH_SHORT).show()
                    },
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = "Arrêter"
                    )
                }
            }

            // Instructions commandes vocales
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 32.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Commandes vocales disponibles:",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    Text(
                        text = "• 'lali nouveau chapitre [titre]'\n" +
                                "• 'lali pause'\n" +
                                "• 'lali démarrer l'enregistrement'\n" +
                                "• 'lali note'\n" +
                                "• 'lali gros blanc'\n" +
                                "• 'lali on reprends à la phrase'",
                        style = MaterialTheme.typography.bodyMedium,
                        lineHeight = 20.sp
                    )
                }
            }
        }

        // Overlay de commande vocale détectée
        AnimatedVisibility(
            visible = showCommandOverlay,
            enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { -it })
        ) {
            CommandOverlay(
                commandType = currentCommandType,
                title = commandTitle,
                message = commandMessage,
                progress = overlayProgress,
                onDismiss = { showCommandOverlay = false }
            )
        }
    }
}

@Composable
fun CommandOverlay(
    commandType: VoiceCommandType?,
    title: String,
    message: String,
    progress: Float,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.7f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        // Carte de commande
        Card(
            modifier = Modifier
                .width(280.dp)
                .shadow(24.dp, RoundedCornerShape(24.dp))
                .clip(RoundedCornerShape(24.dp)),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Icone selon le type de commande
                val (icon, iconColor) = getCommandIcon(commandType)

                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = iconColor
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Titre
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Message
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Barre de progression
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = iconColor,
                    trackColor = iconColor.copy(alpha = 0.2f)
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Texte info
                Text(
                    text = "Commande détectée",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }
        }

        // Bouton fermer (en haut à droite)
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(32.dp)
        ) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(48.dp)
                    .background(
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                        RoundedCornerShape(12.dp)
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Fermer",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

private fun getCommandIcon(commandType: VoiceCommandType?): Pair<ImageVector, Color> {
    val color = MaterialTheme.colorScheme.primary

    return when (commandType) {
        VoiceCommandType.NEW_CHAPTER -> Icons.Default.LibraryAdd to Color(0xFF4CAF50) // Vert
        VoiceCommandType.RESUME_PHRASE -> Icons.Default.Replay to Color(0xFF2196F3) // Bleu
        VoiceCommandType.PAUSE -> Icons.Default.Pause to Color(0xFFFF9800) // Orange
        VoiceCommandType.START_RECORDING -> Icons.Default.PlayArrow to Color(0xFF4CAF50) // Vert
        VoiceCommandType.ADD_NOTE -> Icons.Default.NoteAdd to Color(0xFF9C27B0) // Violet
        VoiceCommandType.LONG_SILENCE -> Icons.Default.VolumeOff to Color(0xFFF44336) // Rouge
        else -> Icons.Default.Mic to color
    }
}