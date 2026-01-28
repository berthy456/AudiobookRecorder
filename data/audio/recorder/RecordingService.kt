package com.lali.audiobookrecorder.features.recording

import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.lali.audiobookrecorder.R
import com.lali.audiobookrecorder.data.audio.recorder.AudioRecorder
import com.lali.audiobookrecorder.domain.model.AudioLevel
import com.lali.audiobookrecorder.domain.model.RecordingState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@AndroidEntryPoint
class RecordingService : Service() {

    @Inject
    lateinit var audioRecorder: AudioRecorder

    private val serviceScope = CoroutineScope(Dispatchers.IO + Job())

    private val _recordingState = MutableStateFlow(RecordingState.IDLE)
    val recordingState: StateFlow<RecordingState> = _recordingState.asStateFlow()

    private val _audioLevel = MutableStateFlow(AudioLevel(0f, 0f, AudioLevel.MIN_DB))
    val audioLevel: StateFlow<AudioLevel> = _audioLevel.asStateFlow()

    private val _elapsedTime = MutableStateFlow(0L)
    val elapsedTime: StateFlow<Long> = _elapsedTime.asStateFlow()

    private var monitoringJob: Job? = null

    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "recording_channel"
        private const val UPDATE_INTERVAL_MS = 100L
    }

    override fun onCreate() {
        super.onCreate()
        Timber.i("RecordingService created")
        startForegroundService()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            when (action) {
                ACTION_START_RECORDING -> {
                    val filePath = intent.getStringExtra(EXTRA_FILE_PATH)
                    filePath?.let { startRecording(it) }
                }
                ACTION_PAUSE_RECORDING -> pauseRecording()
                ACTION_RESUME_RECORDING -> resumeRecording()
                ACTION_STOP_RECORDING -> stopRecording()
                ACTION_ADD_MARKER -> {
                    val markerType = intent.getStringExtra(EXTRA_MARKER_TYPE)
                    addMarker(markerType)
                }
            }
        }
        return START_STICKY
    }

    fun startRecording(filePath: String) {
        if (_recordingState.value == RecordingState.RECORDING) {
            Timber.w("Already recording")
            return
        }

        try {
            audioRecorder.start(filePath)
            _recordingState.value = RecordingState.RECORDING
            startMonitoring()
            updateNotification("Enregistrement en cours")
            Timber.i("Recording started: $filePath")
        } catch (e: Exception) {
            Timber.e(e, "Failed to start recording")
            _recordingState.value = RecordingState.IDLE
        }
    }

    fun pauseRecording() {
        if (_recordingState.value != RecordingState.RECORDING) {
            return
        }

        audioRecorder.pause()
        _recordingState.value = RecordingState.PAUSED
        updateNotification("Enregistrement en pause")
        Timber.i("Recording paused")
    }

    fun resumeRecording() {
        if (_recordingState.value != RecordingState.PAUSED) {
            return
        }

        audioRecorder.resume()
        _recordingState.value = RecordingState.RECORDING
        updateNotification("Enregistrement en cours")
        Timber.i("Recording resumed")
    }

    fun stopRecording() {
        if (_recordingState.value == RecordingState.IDLE) {
            return
        }

        audioRecorder.stop()
        _recordingState.value = RecordingState.STOPPED
        stopMonitoring()
        stopSelf()
        Timber.i("Recording stopped")
    }

    fun addMarker(markerType: String?) {
        if (_recordingState.value == RecordingState.RECORDING) {
            // TODO: Implement marker logic
            Timber.i("Marker added: $markerType at ${elapsedTime.value}ms")
        }
    }

    private fun startMonitoring() {
        monitoringJob = serviceScope.launch {
            while (audioRecorder.isRecording) {
                // Update audio level
                _audioLevel.value = audioRecorder.getAudioLevel()

                // Update elapsed time
                _elapsedTime.value = audioRecorder.durationMs

                delay(UPDATE_INTERVAL_MS)
            }
        }
    }

    private fun stopMonitoring() {
        monitoringJob?.cancel()
        monitoringJob = null
        _audioLevel.value = AudioLevel(0f, 0f, AudioLevel.MIN_DB)
        _elapsedTime.value = 0L
    }

    private fun startForegroundService() {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Enregistrement Audio")
            .setContentText("Prêt à enregistrer")
            .setSmallIcon(R.drawable.ic_mic)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    private fun updateNotification(contentText: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Enregistrement Audio")
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_mic)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        stopMonitoring()
        if (audioRecorder.isRecording) {
            audioRecorder.stop()
        }
        Timber.i("RecordingService destroyed")
    }

    // Constants for Intent actions
    companion object {
        const val ACTION_START_RECORDING = "ACTION_START_RECORDING"
        const val ACTION_PAUSE_RECORDING = "ACTION_PAUSE_RECORDING"
        const val ACTION_RESUME_RECORDING = "ACTION_RESUME_RECORDING"
        const val ACTION_STOP_RECORDING = "ACTION_STOP_RECORDING"
        const val ACTION_ADD_MARKER = "ACTION_ADD_MARKER"

        const val EXTRA_FILE_PATH = "EXTRA_FILE_PATH"
        const val EXTRA_MARKER_TYPE = "EXTRA_MARKER_TYPE"

        fun createStartIntent(context: android.content.Context, filePath: String): Intent {
            return Intent(context, RecordingService::class.java).apply {
                action = ACTION_START_RECORDING
                putExtra(EXTRA_FILE_PATH, filePath)
            }
        }

        fun createPauseIntent(context: android.content.Context): Intent {
            return Intent(context, RecordingService::class.java).apply {
                action = ACTION_PAUSE_RECORDING
            }
        }

        fun createResumeIntent(context: android.content.Context): Intent {
            return Intent(context, RecordingService::class.java).apply {
                action = ACTION_RESUME_RECORDING
            }
        }

        fun createStopIntent(context: android.content.Context): Intent {
            return Intent(context, RecordingService::class.java).apply {
                action = ACTION_STOP_RECORDING
            }
        }

        fun createAddMarkerIntent(context: android.content.Context, markerType: String): Intent {
            return Intent(context, RecordingService::class.java).apply {
                action = ACTION_ADD_MARKER
                putExtra(EXTRA_MARKER_TYPE, markerType)
            }
        }
    }
}