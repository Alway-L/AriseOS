package com.droiddeck.launcher.session

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.droiddeck.launcher.R
import com.droiddeck.launcher.core.FexPreset
import com.droiddeck.launcher.core.GameEnvironment

/** Settings in effect that make games slow or keep some from running, shown before a session starts. Nothing changes until the user picks a fix. */
object LaunchAdvice {
    private const val TAG = "LaunchAdvice"
    private const val IGNORED = "launchAdviceIgnored"
    private const val RECOMMENDED_FEX = "PERFORMANCE_TSO"
    private val SLOW_FEX = setOf("STABILITY", "COMPATIBILITY")
    private val BREAKING_FEX = setOf("EXTREME", "EXTREME_TSO")
    private val FALSE_VALUES = setOf("", "0", "off", "false", "no", "none")

    /** Ids whose state comes and goes by itself, so an ignored one stays ignored. */
    private val PASSING = setOf("heat", "power-saver")

    enum class Effect { SLOW, INCOMPATIBLE }

    class Item(
        val id: String, val title: Int, val detail: Int, val effect: Effect,
        val action: Int = 0, val detailArgs: List<String> = emptyList(), val accept: ((Context) -> Unit)? = null,
        val fix: ((Context) -> Unit)? = null,
    )

    /** The profile a session intent starts with: the game's id, or empty for the Default profile. */
    fun scope(intent: Intent): String {
        val id = intent.getStringExtra(SessionService.EXTRA_GAME_ID)
            ?: intent.getStringExtra(SessionService.EXTRA_STEAM_URL)?.substringAfter("rungameid/", "")
        val number = id?.toULongOrNull() ?: return ""
        // A shortcut's 64-bit game id carries its app id in the upper half.
        val app = if (number > UInt.MAX_VALUE.toULong()) number shr 32 else number
        return app.toString().takeIf { it != "0" && GameEnvironment.validScope(it) }.orEmpty()
    }

    fun items(context: Context, scope: String): List<Item> {
        val config = try {
            GameEnvironmentStore.read(context)
        } catch (e: Exception) {
            Log.w(TAG, "game environment", e)
            GameEnvironment.Config()
        }
        return buildList {
            proton(context, scope)?.let(::add)
            if (SessionPrefs.logsEnabled(context) && SessionPrefs.gameDebugLogsEnabled(context)) add(
                Item("debug-logs", R.string.advice_debug_logs, R.string.advice_debug_logs_detail, Effect.SLOW, R.string.advice_turn_off) {
                    SessionPrefs.setGameDebugLogsEnabled(it, false)
                },
            )
            debugVariables(config, scope)?.let(::add)
            fex(context, config, scope)?.let(::add)
            sync(context, config, scope)?.let(::add)
            if (!SessionPrefs.nativeUserland(context)) {
                if (SessionPrefs.prootNoSeccomp(context)) add(
                    Item("no-seccomp", R.string.perf_seccomp, R.string.advice_seccomp_detail, Effect.SLOW, R.string.advice_turn_off) {
                        SessionPrefs.setProotNoSeccomp(it, false)
                    },
                ) else if (!SessionPrefs.prootFastPath(context)) add(
                    Item("fast-path", R.string.advice_fast_path, R.string.advice_fast_path_detail, Effect.SLOW, R.string.advice_turn_on) {
                        SessionPrefs.setProotFastPath(it, true)
                    },
                )
            }
            val power = context.getSystemService(PowerManager::class.java)
            if (power?.isPowerSaveMode == true) add(
                Item("power-saver", R.string.advice_power_saver, R.string.advice_power_saver_detail, Effect.SLOW, R.string.advice_open_settings) {
                    runCatching { it.startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                },
            )
            if (Build.VERSION.SDK_INT >= 29 && (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE)
                add(Item("heat", R.string.advice_heat, R.string.advice_heat_detail, Effect.SLOW))
        }
    }

    private fun proton(context: Context, scope: String): Item? {
        if (scope.isEmpty()) return null
        val change = GameProton.change(context, scope) ?: return null
        val now = change.now?.display ?: context.getString(R.string.advice_proton_none)
        val back = change.back
        // Accepting the new Proton makes it the one the next change is compared with.
        val accept: (Context) -> Unit = { ctx -> change.now?.let { GameProton.setWorked(ctx, scope, it.name) } }
        return if (back == null) Item(
            "game-proton", R.string.advice_proton, R.string.advice_proton_gone_detail, Effect.INCOMPATIBLE,
            detailArgs = listOf(change.worked, now), accept = accept,
        ) else Item(
            "game-proton", R.string.advice_proton, R.string.advice_proton_detail, Effect.INCOMPATIBLE, R.string.advice_proton_back,
            fix = { ProtonDefault.pickGame(it, scope, ProtonDefault.GameChoice(back.valve, back.dir)) },
            detailArgs = listOf(change.worked, now, back.display), accept = accept,
        )
    }

    private fun debugVariables(config: GameEnvironment.Config, scope: String): Item? {
        fun debugging(name: String, value: String?): Boolean {
            val v = value?.trim()?.lowercase() ?: return false
            return when (name) {
                "PROTON_LOG" -> v !in FALSE_VALUES
                "WINEDEBUG" -> v.split(',').any { it.isNotBlank() && !it.trim().startsWith("-") }
                "DXVK_LOG_LEVEL", "VKD3D_DEBUG", "VKD3D_SHADER_DEBUG" -> v == "debug" || v == "trace"
                "MESA_SHADER_CACHE_DISABLE" -> v == "1" || v == "true" || v == "yes"
                else -> false
            }
        }
        val effective = config.shared + if (scope.isEmpty()) emptyMap() else config.games[scope].orEmpty()
        val names = effective.filter { (name, value) -> debugging(name, value) }.keys
        if (names.isEmpty()) return null
        return Item("debug-variables", R.string.advice_debug_variables, R.string.advice_debug_variables_detail, Effect.SLOW, R.string.advice_remove) { context ->
            var fixed = GameEnvironmentStore.read(context)
            for (where in listOf("", scope).distinct()) for (name in names) {
                if (debugging(name, fixed.entries(where)[name])) fixed = GameEnvironment.withScopeValue(fixed, where, name, null)
            }
            GameEnvironmentStore.save(context, fixed)
        }
    }

    private fun fex(context: Context, config: GameEnvironment.Config, scope: String): Item? {
        val own = if (scope.isEmpty()) null else GameEnvironment.gameFexPreset(config, scope)
        val preset = own ?: SessionPrefs.fexPreset(context)
        val effect = when (preset) {
            in SLOW_FEX -> Effect.SLOW
            in BREAKING_FEX -> Effect.INCOMPATIBLE
            else -> return null
        }
        val detail = if (effect == Effect.SLOW) R.string.advice_fex_slow_detail else R.string.advice_fex_breaking_detail
        return Item("fex-$preset", FexPreset.byId(preset).label, detail, effect, R.string.advice_use_recommended) {
            if (own != null) GameEnvironmentStore.setGameFexPreset(it, scope, RECOMMENDED_FEX)
            else SessionPrefs.setFexPreset(it, RECOMMENDED_FEX)
        }
    }

    private fun sync(context: Context, config: GameEnvironment.Config, scope: String): Item? {
        val own = if (scope.isEmpty()) null else GameEnvironment.gameSync(config, scope)
        if ((own ?: SessionPrefs.syncBackend(context)) != SessionPrefs.SYNC_WINESERVER) return null
        return Item("wineserver", R.string.advice_sync, R.string.advice_sync_detail, Effect.SLOW, R.string.advice_use_recommended) {
            if (own != null) GameEnvironmentStore.setGameSync(it, scope, SessionPrefs.SYNC_NTSYNC)
            else SessionPrefs.setSyncBackend(it, SessionPrefs.SYNC_NTSYNC)
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    private fun ignored(context: Context): Set<String> = prefs(context).getStringSet(IGNORED, null)?.toSet().orEmpty()

    /** What to show for this start. An ignored setting that was put right warns again if it returns. */
    fun due(context: Context, scope: String): List<Item> {
        val items = items(context, scope)
        val ignored = ignored(context)
        val kept = ignored.filterTo(mutableSetOf()) { id -> id in PASSING || items.any { it.id == id } }
        if (kept != ignored) prefs(context).edit().putStringSet(IGNORED, kept).apply()
        return items.filter { it.id !in kept }
    }

    fun ignore(context: Context, items: List<Item>) {
        items.forEach { it.accept?.invoke(context) }
        prefs(context).edit().putStringSet(IGNORED, ignored(context) + items.filter { it.accept == null }.map { it.id }).apply()
    }
}
