package fr.botcsoundmaster

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.AudioAttributes as MediaAudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var soundEffectPlayer: ExoPlayer? = null
    private var activeSoundEffectId: String? = null

    override fun onCreate() {
        super.onCreate()

        val servicePlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(
                MediaAudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .build()
            .apply { volume = DEFAULT_MUSIC_VOLUME }

        activePlayer = servicePlayer
        soundEffectPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(
                MediaAudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SONIFICATION)
                    .build(),
                false,
            )
            .build()
            .apply { repeatMode = Player.REPEAT_MODE_OFF }
        activeService = this
        mediaSession = MediaSession.Builder(this, servicePlayer).build()
    }

    internal fun toggleSoundEffect(id: String, path: String, title: String, volume: Float) {
        val effectPlayer = soundEffectPlayer ?: return
        if ((activeSoundEffectId == id) && (effectPlayer.isPlaying || effectPlayer.playWhenReady)) {
            stopSoundEffect()
            return
        }

        activeSoundEffectId = id
        effectPlayer.volume = volume.coerceIn(0f, 1f)
        val item = MediaItem.Builder()
            .setUri(if (path.startsWith("asset:///")) Uri.parse(path) else Uri.fromFile(java.io.File(path)))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist("BOTC Soundbox").build())
            .build()
        effectPlayer.setMediaItem(item)
        effectPlayer.prepare()
        effectPlayer.play()
    }

    internal fun setSoundEffectVolume(id: String, volume: Float) {
        if (activeSoundEffectId == id) {
            soundEffectPlayer?.volume = volume.coerceIn(0f, 1f)
        }
    }

    internal fun stopSoundEffect() {
        soundEffectPlayer?.run {
            stop()
            clearMediaItems()
        }
        activeSoundEffectId = null
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        soundEffectPlayer?.release()
        soundEffectPlayer = null
        activeSoundEffectId = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        activePlayer = null
        activeService = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        internal var activePlayer: ExoPlayer? = null
            private set

        @Volatile
        private var activeService: PlaybackService? = null

        fun toggleSoundEffect(id: String, path: String, title: String, volume: Float) {
            activeService?.toggleSoundEffect(id, path, title, volume)
        }

        fun setSoundEffectVolume(id: String, volume: Float) {
            activeService?.setSoundEffectVolume(id, volume)
        }

        fun stopSoundEffect() {
            activeService?.stopSoundEffect()
        }
    }
}
