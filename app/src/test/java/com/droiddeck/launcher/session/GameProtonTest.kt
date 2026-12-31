package com.droiddeck.launcher.session

import android.content.Context
import com.droiddeck.launcher.session.ProtonDefault.GameChoice
import com.droiddeck.launcher.session.ProtonDefault.Tool
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class GameProtonTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val game = "2201486956"
    private val valve = Tool("droiddeck-proton-arm64", "Proton Experimental ARM64", "Proton Experimental (ARM64)", true)
    private fun own(version: String) = Tool("DroidDeck-Proton-11-$version", "DroidDeck-Proton 11-$version", "DroidDeck-Proton 11-$version", false)
    private val old = own("19.7")
    private val new = own("19.12")
    private fun setup(tools: List<Tool>, mapped: Tool, picks: Map<String, GameChoice?> = emptyMap()) =
        GameProton.Setup(tools, picks, mapOf("0" to mapped.name, game to mapped.name), mapped.name)

    @Before @After fun clean() {
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit()
        steam().deleteRecursively()
        File(context.filesDir, "proton-history.txt").delete()
    }

    private fun steam() = SessionPrefs.steamRoot(context, "arm64")

    private fun install(tool: Tool) {
        val folder = File(steam(), "compatibilitytools.d/${tool.dir}").apply { mkdirs() }
        File(folder, "toolmanifest.vdf").writeText("")
        File(folder, "compatibilitytool.vdf").writeText(
            "\"compatibilitytools\"\n{\n\"compat_tools\"\n{\n\"${tool.name}\"\n{\n\"from_oslist\" \"windows\"\n}\n}\n}\n",
        )
    }

    private fun map(tool: Tool) {
        File(steam(), "config").mkdirs()
        File(steam(), "config/config.vdf").writeText("\"CompatToolMapping\"\n{\n\"$game\"\n{\n\"name\" \"${tool.name}\"\n}\n}\n")
    }

    @Test fun anUpdateOfTheSameProtonIsNotAChange() {
        assertEquals(new, setup(listOf(valve, new), old).tool(game))
        assertNull(GameProton.change(setup(listOf(valve, new), old), game, old.name))
        assertNull(GameProton.change(setup(listOf(valve, new), old), game, null))
    }

    @Test fun fallingBackToAnotherProtonIsAChangeWithTheWayBack() {
        val change = GameProton.change(setup(listOf(valve, new), valve), game, old.name)!!
        assertEquals(valve, change.now)
        assertEquals(new, change.back)
        assertNull(GameProton.change(setup(listOf(valve), valve), game, old.name)!!.back)
    }

    @Test fun theAppsPickComesFirst() {
        val picked = setup(listOf(valve, new), valve, mapOf(game to GameChoice(false, new.dir)))
        assertEquals(new, picked.tool(game))
        assertEquals(valve, picked.tool("70"))
    }

    @Test fun removingAProtonNamesTheGamesItMoves() {
        val now = setup(listOf(valve, new), new)
        assertEquals(listOf("Mercenaries 2" to valve), GameProton.movedByRemoval(now, setOf(new.dir), listOf(game to "Mercenaries 2")))
        assertEquals(emptyList<Any>(), GameProton.movedByRemoval(now, setOf("GE-Proton11-7"), listOf(game to "Mercenaries 2")))
    }

    @Test fun theWarningOffersThePreviousProtonAndClearsOncePicked() {
        install(new)
        install(own("1.0").copy(name = "Other-Proton-1", dir = "Other-Proton-1"))
        map(Tool("Other-Proton-1", "", "", false))
        assertEquals(emptyList<String>(), LaunchAdvice.due(context, game).map { it.id })
        GameProton.setWorked(context, game, old.name)
        val item = LaunchAdvice.due(context, game).single()
        assertEquals("game-proton", item.id)
        item.fix!!(context)
        assertEquals(new.name, GameProton.setup(context).tool(game)?.name)
        assertEquals(emptyList<String>(), LaunchAdvice.due(context, game).map { it.id })
        assertTrue(GameProton.history(context).single().endsWith("game $game set to ${new.dir}"))
    }

    @Test fun ignoringTheWarningKeepsTheNewProtonAndStillWarnsOfTheNextChange() {
        install(new)
        install(own("1.0").copy(name = "Other-Proton-1", dir = "Other-Proton-1"))
        map(Tool("Other-Proton-1", "", "", false))
        GameProton.setWorked(context, game, old.name)
        LaunchAdvice.ignore(context, LaunchAdvice.due(context, game))
        assertEquals(emptyList<String>(), LaunchAdvice.due(context, game).map { it.id })
        map(new)
        assertEquals(listOf("game-proton"), LaunchAdvice.due(context, game).map { it.id })
    }
}
