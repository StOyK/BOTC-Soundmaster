package fr.botcsoundmaster

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.soundmasterDataStore by preferencesDataStore(name = "soundmaster")
private val LIBRARY_KEY = stringPreferencesKey("audio_library")
private val BUNDLED_AUDIO_SEEDED_KEY = booleanPreferencesKey("bundled_audio_seeded_v5")
const val DEFAULT_MUSIC_VOLUME = 0.75f
const val COUNTDOWN_SOUND_KEY = "countdown_10s"
const val DAY_WAKE_KEY = "day_wake"
const val DAY_GATHERING_KEY = "day_gathering"
const val NIGHT_TRANSITION_KEY = "night_transition"

data class SoundboxSound(
    val id: String,
    val name: String,
    val path: String,
    val iconKey: String = "sound_wave",
    val volume: Float = DEFAULT_MUSIC_VOLUME,
)

private val soundboxIconOrder = listOf(
    "scream",
    "lightning",
    "heartbeat",
    "applause",
    "demon_laugh",
    "toot",
    "drum_roll",
    "countdown",
)

data class SoundLibrary(
    val files: Map<String, List<String>> = emptyMap(),
    val volumes: Map<String, Float> = emptyMap(),
    val soundboxSounds: List<SoundboxSound> = emptyList(),
    val countdownSoundPath: String? = null,
    val themeAmbiences: Map<String, Map<String, List<String>>> = emptyMap(),
    val selectedThemeId: String = SoundThemes.DEFAULT_ID,
) {
    fun volumeFor(momentKey: String): Float = volumes[momentKey] ?: when (momentKey) {
        "day" -> 0.75f
        "evening" -> 0.25f
        "night" -> 1f
        else -> DEFAULT_MUSIC_VOLUME
    }
}

private data class BundledAudioAsset(
    val id: String,
    val assetPath: String,
    val libraryKey: String? = null,
    val soundboxName: String? = null,
    val iconKey: String? = null,
    val countdown: Boolean = false,
)

private val bundledAudioAssets = listOf(
    BundledAudioAsset("transition_day_wake", "audio/transitions/reveil.mp3", libraryKey = DAY_WAKE_KEY),
    BundledAudioAsset("transition_day_gathering", "audio/transitions/rassemblement.mp3", libraryKey = DAY_GATHERING_KEY),
    BundledAudioAsset("transition_night", "audio/transitions/coucher.mp3", libraryKey = NIGHT_TRANSITION_KEY),
    BundledAudioAsset("sound_wilhelm", "audio/soundbox/wilhelm.mp3", soundboxName = "Cri · Wilhelm", iconKey = "scream"),
    BundledAudioAsset("sound_lightning", "audio/soundbox/eclair.mp3", soundboxName = "Éclair", iconKey = "lightning"),
    BundledAudioAsset("sound_heartbeat", "audio/soundbox/coeur.mp3", soundboxName = "Battement de cœur", iconKey = "heartbeat"),
    BundledAudioAsset("sound_applause", "audio/soundbox/applause.mp3", soundboxName = "Applaudissements", iconKey = "applause"),
    BundledAudioAsset("sound_laugh", "audio/soundbox/rire-evil.mp3", soundboxName = "Rire démoniaque", iconKey = "demon_laugh"),
    BundledAudioAsset("sound_toot", "audio/soundbox/pouic-pouic.mp3", soundboxName = "Pouet", iconKey = "toot"),
    BundledAudioAsset("sound_drumroll", "audio/soundbox/drumroll.mp3", soundboxName = "Roulement de tambour", iconKey = "drum_roll"),
    BundledAudioAsset("countdown_10s", "audio/countdown/decompte.mp3", countdown = true),
)

class SoundStore(context: Context) {
    private val store = context.soundmasterDataStore

    val library: Flow<SoundLibrary> = store.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { preferences -> decode(preferences[LIBRARY_KEY].orEmpty()) }

    suspend fun seedBundledSounds() {
        if (store.data.first()[BUNDLED_AUDIO_SEEDED_KEY] == true) return

        val paths = bundledAudioAssets.associate { asset ->
            asset.id to "asset:///${asset.assetPath}"
        }

        store.edit { preferences ->
            if (preferences[BUNDLED_AUDIO_SEEDED_KEY] == true) return@edit
            var current = decode(preferences[LIBRARY_KEY].orEmpty())
            val renamedBundledPaths = mapOf(
                "asset:///audio/transitions/coq.mp3" to "asset:///audio/transitions/reveil.mp3",
                "asset:///audio/transitions/loup.mp3" to "asset:///audio/transitions/coucher.mp3",
                "asset:///audio/transitions/cloches.mp3" to "asset:///audio/transitions/rassemblement.mp3",
                "asset:///audio/countdown/10-secondes.mp3" to "asset:///audio/countdown/decompte.mp3",
            )
            fun migrateBundledPath(path: String): String = renamedBundledPaths[path] ?: path
            current = current.copy(
                files = current.files.mapValues { (_, paths) -> paths.map(::migrateBundledPath).distinct() },
                soundboxSounds = current.soundboxSounds.map { sound ->
                    sound.copy(path = migrateBundledPath(sound.path))
                },
                countdownSoundPath = current.countdownSoundPath?.let(::migrateBundledPath),
            )
            val previousSharedTransition = "asset:///audio/transitions/rassemblement.mp3"
            val previousAmbiences = mapOf(
                "day_ambience" to "asset:///audio/ambience/journee.mp3",
                "evening_ambience" to "asset:///audio/ambience/soir.mp3",
                "night_ambience" to "asset:///audio/ambience/nuit.mp3",
            )
            val oldDayWake = current.files["day_transition"].orEmpty()
                .filterNot { it == previousSharedTransition }
            val oldDayGathering = current.files["evening_transition"].orEmpty()
            val oldNightTransition = current.files[NIGHT_TRANSITION_KEY].orEmpty()
                .filterNot { it == previousSharedTransition }
            val migratedFiles = current.files
                .filterKeys { it !in setOf("day_transition", "evening_transition") }
                .mapValues { (key, paths) ->
                    previousAmbiences[key]?.let { oldPath -> paths - oldPath } ?: paths
                }
                .toMutableMap()
                .apply {
                    val wakePaths = (get(DAY_WAKE_KEY).orEmpty() + oldDayWake).distinct()
                    val gatheringPaths = (get(DAY_GATHERING_KEY).orEmpty() + oldDayGathering).distinct()
                    val nightPaths = (get(NIGHT_TRANSITION_KEY).orEmpty() + oldNightTransition).distinct()
                    if (wakePaths.isNotEmpty()) put(DAY_WAKE_KEY, wakePaths)
                    if (gatheringPaths.isNotEmpty()) put(DAY_GATHERING_KEY, gatheringPaths)
                    if (nightPaths.isNotEmpty()) put(NIGHT_TRANSITION_KEY, nightPaths)
                }
            current = current.copy(
                files = migratedFiles,
                soundboxSounds = current.soundboxSounds.filterNot {
                    it.id == "sound_rooster" || it.id == "sound_wolf"
                },
            )
            bundledAudioAssets.forEach { asset ->
                val path = paths.getValue(asset.id)
                current = when {
                    asset.libraryKey != null -> {
                        val existing = current.files[asset.libraryKey].orEmpty()
                        if (path in existing) current
                        else current.copy(files = current.files + (asset.libraryKey to (existing + path)))
                    }
                    asset.countdown -> current.copy(countdownSoundPath = current.countdownSoundPath ?: path)
                    asset.soundboxName != null && current.soundboxSounds.none { it.id == asset.id } -> {
                        current.copy(
                            soundboxSounds = current.soundboxSounds + SoundboxSound(
                                id = asset.id,
                                name = asset.soundboxName,
                                path = path,
                                iconKey = asset.iconKey ?: "sound_wave",
                            ),
                        )
                    }
                    else -> current
                }
            }
            preferences[LIBRARY_KEY] = encode(current)
            preferences[BUNDLED_AUDIO_SEEDED_KEY] = true
        }
    }

    suspend fun addFile(key: String, path: String) {
        updateLibrary { current ->
            current.copy(files = current.files + (key to (current.files[key].orEmpty() + path)))
        }
    }

    suspend fun removeFile(key: String, path: String) {
        updateLibrary { current ->
            val remaining = current.files[key].orEmpty() - path
            current.copy(files = if (remaining.isEmpty()) current.files - key else current.files + (key to remaining))
        }
    }

    suspend fun addThemeAmbience(themeId: String, momentKey: String, path: String) {
        if (SoundThemes.find(themeId) == null) return
        updateLibrary { current ->
            val themeFiles = current.themeAmbiences[themeId].orEmpty()
            val paths = themeFiles[momentKey].orEmpty()
            current.copy(
                themeAmbiences = current.themeAmbiences +
                    (themeId to (themeFiles + (momentKey to (paths + path)))),
            )
        }
    }

    suspend fun removeThemeAmbience(themeId: String, momentKey: String, path: String) {
        updateLibrary { current ->
            val themeFiles = current.themeAmbiences[themeId].orEmpty()
            val remaining = themeFiles[momentKey].orEmpty() - path
            val updatedTheme = if (remaining.isEmpty()) themeFiles - momentKey
            else themeFiles + (momentKey to remaining)
            val updatedAmbiences = if (updatedTheme.isEmpty()) current.themeAmbiences - themeId
            else current.themeAmbiences + (themeId to updatedTheme)
            current.copy(themeAmbiences = updatedAmbiences)
        }
    }

    suspend fun setSelectedTheme(themeId: String) {
        if (SoundThemes.find(themeId) == null) return
        updateLibrary { current -> current.copy(selectedThemeId = themeId) }
    }

    suspend fun setVolume(momentKey: String, volume: Float) {
        updateLibrary { current ->
            current.copy(volumes = current.volumes + (momentKey to volume.coerceIn(0f, 1f)))
        }
    }

    suspend fun setCountdownSound(path: String?) {
        updateLibrary { current -> current.copy(countdownSoundPath = path) }
    }

    suspend fun addSoundboxSound(sound: SoundboxSound) {
        updateLibrary { current ->
            current.copy(soundboxSounds = current.soundboxSounds + sound)
        }
    }

    suspend fun setSoundboxVolume(id: String, volume: Float) {
        updateLibrary { current ->
            current.copy(
                soundboxSounds = current.soundboxSounds.map { sound ->
                    if (sound.id == id) sound.copy(volume = volume.coerceIn(0f, 1f)) else sound
                },
            )
        }
    }

    suspend fun removeSoundboxSound(id: String) {
        updateLibrary { current ->
            current.copy(soundboxSounds = current.soundboxSounds.filterNot { (soundId, _, _) -> soundId == id })
        }
    }

    private suspend fun updateLibrary(transform: (SoundLibrary) -> SoundLibrary) {
        store.edit { preferences ->
            val current = decode(preferences[LIBRARY_KEY].orEmpty())
            preferences[LIBRARY_KEY] = encode(transform(current))
        }
    }

    private fun decode(raw: String): SoundLibrary = runCatching {
        if (raw.isBlank()) return@runCatching SoundLibrary()
        val root = JSONObject(raw)

        fun readPaths(value: Any?): List<String> = when (value) {
            is JSONArray -> buildList {
                for (index in 0 until value.length()) {
                    value.optString(index).takeIf(String::isNotBlank)?.let(::add)
                }
            }
            is String -> listOf(value).filter(String::isNotBlank)
            else -> emptyList()
        }

        val legacyAmbienceKeys = mapOf(
            "day_ambience" to "day",
            "night_ambience" to "night",
        )
        val audio = root.optJSONObject("files") ?: JSONObject()
        val storedFiles = buildMap {
            val keys = audio.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val paths = readPaths(audio.opt(key))
                if (key !in legacyAmbienceKeys && paths.isNotEmpty()) put(key, paths)
            }
        }
        val storedAmbiences = root.optJSONObject("ambiencesByTheme") ?: JSONObject()
        val themeAmbiencesFromJson = buildMap {
            val themeKeys = storedAmbiences.keys()
            while (themeKeys.hasNext()) {
                val themeId = themeKeys.next()
                val momentsJson = storedAmbiences.optJSONObject(themeId) ?: continue
                val moments = buildMap {
                    val momentKeys = momentsJson.keys()
                    while (momentKeys.hasNext()) {
                        val momentKey = momentKeys.next()
                        if (momentKey == "evening") continue
                        val paths = readPaths(momentsJson.opt(momentKey))
                        if (paths.isNotEmpty()) put(momentKey, paths)
                    }
                }
                if (moments.isNotEmpty()) put(themeId, moments)
            }
        }
        val legacyThemeFiles = legacyAmbienceKeys.mapNotNull { (oldKey, momentKey) ->
            val paths = readPaths(audio.opt(oldKey))
            if (paths.isEmpty()) null else momentKey to paths
        }.toMap()
        val medievalAmbiences = themeAmbiencesFromJson[SoundThemes.DEFAULT_ID].orEmpty()
        val migratedMedieval = legacyThemeFiles.entries.fold(medievalAmbiences) { current, (momentKey, paths) ->
            current + (momentKey to ((current[momentKey].orEmpty() + paths).distinct()))
        }
        val themeAmbiences = if (migratedMedieval.isEmpty()) themeAmbiencesFromJson
        else themeAmbiencesFromJson + (SoundThemes.DEFAULT_ID to migratedMedieval)

        val volumesJson = root.optJSONObject("volumes") ?: JSONObject()
        val volumes = buildMap {
            val keys = volumesJson.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                put(key, volumesJson.getDouble(key).toFloat().coerceIn(0f, 1f))
            }
        }
        var countdownSoundPath = root.optString("countdownSound")
            .takeIf(String::isNotBlank)
        val soundboxSounds = buildList {
            val sounds = root.optJSONArray("soundbox") ?: JSONArray()
            for (index in 0 until sounds.length()) {
                val sound = sounds.optJSONObject(index) ?: continue
                val id = sound.optString("id")
                val name = sound.optString("name")
                val path = sound.optString("path")
                if (id.isNotBlank() && name.isNotBlank() && path.isNotBlank()) {
                    val iconKey = sound.optString("icon")
                        .takeIf(String::isNotBlank)
                        ?: soundboxIconOrder.getOrElse(index) { "sound_wave" }
                    if (iconKey == "countdown") {
                        if (countdownSoundPath == null) countdownSoundPath = path
                    } else {
                        val volume = sound.optDouble("volume", DEFAULT_MUSIC_VOLUME.toDouble())
                            .toFloat()
                            .coerceIn(0f, 1f)
                        add(SoundboxSound(id, name, path, iconKey, volume))
                    }
                }
            }
        }
        val requestedThemeId = root.optString("selectedThemeId")
        SoundLibrary(
            files = storedFiles,
            volumes = volumes,
            soundboxSounds = soundboxSounds,
            countdownSoundPath = countdownSoundPath,
            themeAmbiences = themeAmbiences,
            selectedThemeId = SoundThemes.find(requestedThemeId)?.id ?: SoundThemes.DEFAULT_ID,
        )
    }.getOrDefault(SoundLibrary())

    private fun encode(library: SoundLibrary): String {
        val files = JSONObject()
        library.files.forEach { (key, paths) -> files.put(key, JSONArray(paths)) }
        val ambiencesByTheme = JSONObject()
        library.themeAmbiences.forEach { (themeId, moments) ->
            val momentObject = JSONObject()
            moments.forEach { (momentKey, paths) -> momentObject.put(momentKey, JSONArray(paths)) }
            ambiencesByTheme.put(themeId, momentObject)
        }
        val volumes = JSONObject()
        library.volumes.forEach { (key, volume) -> volumes.put(key, volume) }
        val soundbox = JSONArray()
        library.soundboxSounds.forEach { (id, name, path, iconKey, volume) ->
            soundbox.put(
                JSONObject()
                    .put("id", id)
                    .put("name", name)
                    .put("path", path)
                    .put("icon", iconKey)
                    .put("volume", volume),
            )
        }
        return JSONObject()
            .put("files", files)
            .put("ambiencesByTheme", ambiencesByTheme)
            .put("selectedThemeId", library.selectedThemeId)
            .put("volumes", volumes)
            .put("soundbox", soundbox)
            .put("countdownSound", library.countdownSoundPath ?: JSONObject.NULL)
            .toString()
    }
}
