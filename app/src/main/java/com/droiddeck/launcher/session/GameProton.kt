package com.droiddeck.launcher.session

import android.content.Context
import com.droiddeck.launcher.session.ProtonDefault.GameChoice
import com.droiddeck.launcher.session.ProtonDefault.Tool
import com.droiddeck.launcher.storage.SteamStorage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The Proton each game starts with, following droiddeck-proton-run's choose_tool, and the one it last ran well with. */
object GameProton {
    const val WORKED_MS = 3L * 60 * 1000
    private const val WORKED = "gameProtonWorked."
    private const val HISTORY = "proton-history.txt"
    private const val HISTORY_LINES = 30
    private val FAMILY = Regex("^(.*?[A-Za-z])-?\\d")
    private val WINDOWS = Regex("\"from_oslist\"\\s+\"[^\"]*windows", RegexOption.IGNORE_CASE)

    class Change(val worked: String, val now: Tool?, val back: Tool?)

    class Setup(val tools: List<Tool>, val picks: Map<String, GameChoice?>, val mapping: Map<String, String>, val default: String?) {
        fun without(dirs: Set<String>) = Setup(tools.filterNot { !it.valve && it.dir in dirs }, picks, mapping, default)

        fun tool(scope: String): Tool? {
            picks[scope]?.let { pick -> tools.firstOrNull { it.valve == pick.valve && it.dir == pick.dir }?.let { return it } }
            for (name in listOfNotNull(mapping[scope], mapping["0"])) (named(name) ?: sameFamily(name))?.let { return it }
            return default?.let(::named) ?: named(SteamStorage.ARM_TOOL) ?: named(SteamStorage.ARM_11_TOOL) ?: tools.minByOrNull { it.name }
        }

        fun named(name: String): Tool? = tools.firstOrNull { it.name == name }

        fun sameFamily(name: String): Tool? {
            val wanted = family(name) ?: return null
            return tools.filter { family(it.name) == wanted }.maxWithOrNull { a, b -> ProtonExtras.compareVersions(a.name, b.name) }
        }
    }

    internal fun family(name: String): String? = FAMILY.find(name)?.groupValues?.get(1)

    internal fun change(setup: Setup, scope: String, worked: String?): Change? {
        if (worked == null) return null
        val now = setup.tool(scope)
        if (now != null && (now.name == worked || family(worked) != null && family(now.name) == family(worked))) return null
        return Change(worked, now, setup.named(worked) ?: setup.sameFamily(worked))
    }

    fun setup(context: Context): Setup {
        val steam = SessionPrefs.steamRoot(context, "arm64")
        val state = ProtonDefault.state(context)
        val tools = File(steam, "compatibilitytools.d").listFiles().orEmpty().sortedBy { it.name }.mapNotNull { folder ->
            val vdf = read(File(folder, "compatibilitytool.vdf")) ?: return@mapNotNull null
            if (!WINDOWS.containsMatchIn(vdf) || !File(folder, "toolmanifest.vdf").isFile) return@mapNotNull null
            val name = SteamStorage.compatToolName(vdf) ?: folder.name
            state.tools.firstOrNull { it.valve && it.name == name } ?: Tool(name, folder.name, folder.name, false)
        }
        return Setup(tools, ProtonDefault.games(context), SteamStorage.compatMappings(read(File(steam, "config/config.vdf")).orEmpty()), state.default)
    }

    fun change(context: Context, scope: String): Change? {
        val worked = worked(context, scope) ?: return null
        return change(setup(context), scope, worked)
    }

    fun worked(context: Context, scope: String): String? = prefs(context).getString(WORKED + scope, null)

    fun setWorked(context: Context, scope: String, name: String) {
        prefs(context).edit().putString(WORKED + scope, name).apply()
    }

    fun forget(context: Context, scope: String) {
        prefs(context).edit().remove(WORKED + scope).apply()
    }

    /** Games on the Protons in [dirs], as name to the Proton each one would start with once they are gone. */
    fun movedByRemoval(setup: Setup, dirs: Set<String>, games: List<Pair<String, String>>): List<Pair<String, Tool?>> {
        val left = setup.without(dirs)
        return games.filter { (scope, _) -> setup.tool(scope)?.let { !it.valve && it.dir in dirs } == true }
            .map { (scope, name) -> name to left.tool(scope) }
    }

    @Synchronized
    fun note(context: Context, text: String) {
        val file = File(context.filesDir, HISTORY)
        val line = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()) + "  " + text
        runCatching { file.writeText((history(context) + line).takeLast(HISTORY_LINES).joinToString("\n") + "\n") }
    }

    fun history(context: Context): List<String> = read(File(context.filesDir, HISTORY))?.lines()?.filter { it.isNotBlank() }.orEmpty()

    private fun read(file: File): String? = runCatching { file.readText() }.getOrNull()

    private fun prefs(context: Context) = context.getSharedPreferences("session", Context.MODE_PRIVATE)
}
