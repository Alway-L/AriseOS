package com.droiddeck.launcher.session

import android.content.Context
import android.content.Intent
import com.droiddeck.launcher.core.GameEnvironment
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class LaunchAdviceTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val game = "2201486956"

    @Before @After fun clean() {
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "game-environment.json").delete()
    }

    private fun ids(scope: String = game) = LaunchAdvice.due(context, scope).map { it.id }

    @Test fun recommendedSettingsRaiseNothing() {
        assertEquals(emptyList<String>(), ids())
        assertEquals(emptyList<String>(), ids(""))
    }

    @Test fun debugLogsStayOnUntilTheUserTurnsThemOff() {
        SessionPrefs.setGameDebugLogsEnabled(context, true)
        val item = LaunchAdvice.due(context, game).single()
        assertEquals("debug-logs", item.id)
        assertTrue(SessionPrefs.gameDebugLogsEnabled(context))
        item.fix!!(context)
        assertEquals(emptyList<String>(), ids())
    }

    @Test fun theGamesOwnProfileIsTheOneCheckedAndFixed() {
        GameEnvironmentStore.setGameFexPreset(context, game, "STABILITY")
        GameEnvironmentStore.setGameSync(context, game, SessionPrefs.SYNC_WINESERVER)
        assertEquals(listOf("fex-STABILITY", "wineserver"), ids())
        assertEquals(emptyList<String>(), ids("1"))
        LaunchAdvice.due(context, game).forEach { it.fix!!(context) }
        assertEquals(emptyList<String>(), ids())
    }

    @Test fun debugVariablesAreRemovedAndQuietOnesKept() {
        GameEnvironmentStore.save(context, GameEnvironment.Config(shared = mapOf("WINEDEBUG" to "-all"), games = mapOf(game to mapOf("WINEDEBUG" to "+seh", "PROTON_LOG" to "0"))))
        val item = LaunchAdvice.due(context, game).single()
        assertEquals("debug-variables", item.id)
        item.fix!!(context)
        assertEquals(mapOf("WINEDEBUG" to "-all"), GameEnvironmentStore.read(context).shared)
        assertEquals(mapOf("PROTON_LOG" to "0"), GameEnvironmentStore.read(context).games[game])
    }

    @Test fun anIgnoredSettingWarnsAgainAfterItWasPutRight() {
        SessionPrefs.setProotFastPath(context, false)
        LaunchAdvice.ignore(context, LaunchAdvice.due(context, game))
        assertEquals(emptyList<String>(), ids())
        SessionPrefs.setProotFastPath(context, true)
        assertEquals(emptyList<String>(), ids())
        SessionPrefs.setProotFastPath(context, false)
        assertEquals(listOf("fast-path"), ids())
    }

    @Test fun theProfileComesFromTheSessionIntent() {
        assertEquals(game, LaunchAdvice.scope(Intent().putExtra(SessionService.EXTRA_GAME_ID, game)))
        assertEquals("1263550", LaunchAdvice.scope(Intent().putExtra(SessionService.EXTRA_STEAM_URL, "steam://rungameid/1263550")))
        assertEquals(game, LaunchAdvice.scope(Intent().putExtra(SessionService.EXTRA_STEAM_URL, "steam://rungameid/9455314478624145408")))
        assertEquals("", LaunchAdvice.scope(Intent()))
    }
}
