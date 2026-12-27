package dev.signalengine.core.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.signalengine.core.model.BenchmarkResult
import dev.signalengine.core.model.DefaultModelCatalog
import dev.signalengine.core.model.HardwareDelegate
import dev.signalengine.core.model.ModelRole
import dev.signalengine.core.model.ScheduleConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.signalEngineDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "signal_engine_preferences",
)

class AppPreferencesStore(
    private val dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.applicationContext.signalEngineDataStore)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    private val safePreferences: Flow<Preferences> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }

    val scheduleConfigFlow: Flow<ScheduleConfig> = safePreferences.map { prefs ->
        val raw = prefs[KEY_SCHEDULE_CONFIG_JSON]
        if (raw.isNullOrBlank()) {
            ScheduleConfig()
        } else {
            runCatching { json.decodeFromString<ScheduleConfig>(raw) }
                .getOrDefault(ScheduleConfig())
        }
    }

    suspend fun updateScheduleConfig(config: ScheduleConfig) {
        dataStore.edit { prefs ->
            prefs[KEY_SCHEDULE_CONFIG_JSON] = json.encodeToString(config)
        }
    }

    val activePrimaryModelIdFlow: Flow<String> = safePreferences.map { prefs ->
        prefs[KEY_ACTIVE_PRIMARY_MODEL_ID] ?: DEFAULT_PRIMARY_MODEL_ID
    }

    suspend fun setActivePrimaryModelId(modelId: String) {
        dataStore.edit { prefs ->
            prefs[KEY_ACTIVE_PRIMARY_MODEL_ID] = modelId
        }
    }

    val activeEmbeddingModelIdFlow: Flow<String> = safePreferences.map { prefs ->
        prefs[KEY_ACTIVE_EMBEDDING_MODEL_ID] ?: DEFAULT_EMBEDDING_MODEL_ID
    }

    suspend fun setActiveEmbeddingModelId(modelId: String) {
        dataStore.edit { prefs ->
            prefs[KEY_ACTIVE_EMBEDDING_MODEL_ID] = modelId
        }
    }

    fun modelDelegateFlow(modelId: String): Flow<HardwareDelegate> = safePreferences.map { prefs ->
        val raw = prefs[delegateKey(modelId)]
        if (raw.isNullOrBlank()) {
            HardwareDelegate.AUTO
        } else {
            runCatching { HardwareDelegate.valueOf(raw) }.getOrDefault(HardwareDelegate.AUTO)
        }
    }

    suspend fun setModelDelegate(modelId: String, delegate: HardwareDelegate) {
        dataStore.edit { prefs ->
            prefs[delegateKey(modelId)] = delegate.name
        }
    }

    val noiseBlocklistFlow: Flow<List<String>> = safePreferences.map { prefs ->
        val raw = prefs[KEY_NOISE_BLOCKLIST_JSON]
        if (raw.isNullOrBlank()) {
            DEFAULT_NOISE_BLOCKLIST
        } else {
            runCatching { json.decodeFromString<List<String>>(raw) }
                .getOrDefault(DEFAULT_NOISE_BLOCKLIST)
        }
    }

    suspend fun setNoiseBlocklist(terms: List<String>) {
        val cleaned = terms.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        dataStore.edit { prefs ->
            prefs[KEY_NOISE_BLOCKLIST_JSON] = json.encodeToString(cleaned)
        }
    }

    val darkThemeOverrideFlow: Flow<Boolean?> = safePreferences.map { prefs ->
        prefs[KEY_DARK_THEME_OVERRIDE]
    }

    suspend fun setDarkThemeOverride(darkTheme: Boolean?) {
        dataStore.edit { prefs ->
            if (darkTheme == null) {
                prefs.remove(KEY_DARK_THEME_OVERRIDE)
            } else {
                prefs[KEY_DARK_THEME_OVERRIDE] = darkTheme
            }
        }
    }

    val lastBenchmarkJsonFlow: Flow<String?> = safePreferences.map { prefs ->
        prefs[KEY_LAST_BENCHMARK_JSON]
    }

    val lastBenchmarkResultFlow: Flow<BenchmarkResult?> = lastBenchmarkJsonFlow.map { raw ->
        if (raw.isNullOrBlank()) {
            null
        } else {
            runCatching { json.decodeFromString<BenchmarkResult>(raw) }.getOrNull()
        }
    }

    suspend fun saveBenchmarkResult(result: BenchmarkResult) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_BENCHMARK_JSON] = json.encodeToString(result)
        }
    }

    val huggingFaceTokenFlow: Flow<String> = safePreferences.map { prefs ->
        prefs[KEY_HF_TOKEN].orEmpty()
    }

    suspend fun setHuggingFaceToken(token: String) {
        val cleaned = token.trim()
        dataStore.edit { prefs ->
            if (cleaned.isEmpty()) {
                prefs.remove(KEY_HF_TOKEN)
            } else {
                prefs[KEY_HF_TOKEN] = cleaned
            }
        }
    }

    private fun delegateKey(modelId: String): Preferences.Key<String> =
        stringPreferencesKey("model_delegate_$modelId")

    companion object {
        private val KEY_SCHEDULE_CONFIG_JSON = stringPreferencesKey("schedule_config_json")
        private val KEY_ACTIVE_PRIMARY_MODEL_ID = stringPreferencesKey("active_primary_model_id")
        private val KEY_ACTIVE_EMBEDDING_MODEL_ID = stringPreferencesKey("active_embedding_model_id")
        private val KEY_NOISE_BLOCKLIST_JSON = stringPreferencesKey("noise_blocklist_json")
        private val KEY_DARK_THEME_OVERRIDE = booleanPreferencesKey("dark_theme_override")
        private val KEY_LAST_BENCHMARK_JSON = stringPreferencesKey("last_benchmark_json")
        private val KEY_HF_TOKEN = stringPreferencesKey("hf_access_token")

        val DEFAULT_PRIMARY_MODEL_ID: String =
            DefaultModelCatalog.defaultForRole(ModelRole.PRIMARY_SLM)?.id ?: "qwen3-0.6b-int4"

        val DEFAULT_EMBEDDING_MODEL_ID: String =
            DefaultModelCatalog.defaultForRole(ModelRole.EMBEDDING)?.id ?: "embeddinggemma2-270m"

        val DEFAULT_NOISE_BLOCKLIST: List<String> = listOf(
            "sponsored",
            "webinar",
            "press release",
            "buy now",
            "partner content",
            "limited time offer",
        )
    }
}
