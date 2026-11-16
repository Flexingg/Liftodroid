package app.liftodroid.ui.quest

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.liftodroid.AppContainer
import app.liftodroid.data.QuestRepository
import app.liftodroid.data.QuestSave
import app.liftodroid.domain.quest.EventKind
import app.liftodroid.domain.quest.QuestEngine
import app.liftodroid.domain.quest.QuestEvent
import app.liftodroid.domain.quest.QuestState
import app.liftodroid.domain.quest.Skills
import app.liftodroid.domain.quest.Tree
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.ZoneId

/** The screen's own state on top of the save: the reps being dialled in, a trial in progress, an open sheet. */
data class QuestLocal(
    val reps: Int? = null,
    val trial: String? = null,
    val sheet: String? = null,
    val gauntlet: List<Pair<String, Int>>? = null,
    val celebration: Celebration? = null,
)

data class Celebration(val title: String, val events: List<QuestEvent>, val xp: Int)

data class QuestUi(
    val state: QuestState,
    val save: QuestSave,
    val local: QuestLocal,
    val now: Long,
) {
    /** The tree on screen: the one you picked, else the one you trained last, else Push. */
    val tree: Tree
        get() = local.trial?.let { Skills[it]?.tree }
            ?: save.tree?.let { t -> Tree.entries.firstOrNull { it.name == t } }
            ?: state.lastTree ?: Tree.PUSH

    val focus: String
        get() = local.trial
            ?: (save.focusByTree[tree.name] ?: save.focus?.takeIf { tree == Tree.PUSH })?.takeIf { state.nodes[it]?.unlocked == true && Skills[it]?.tree == tree }
            ?: state.frontier(tree).node.id

    val reps: Int get() = local.reps ?: if (local.trial != null) state.node(focus).node.ranks[0] else QuestEngine.suggestedReps(state.node(focus))
}

class QuestViewModel(private val app: AppContainer, private val zone: () -> ZoneId = ZoneId::systemDefault) : ViewModel() {
    private val local = MutableStateFlow(QuestLocal())
    private val now = MutableStateFlow(System.currentTimeMillis())

    val ui: StateFlow<QuestUi?> = combine(app.quest.save, local, now) { save, l, t ->
        QuestUi(QuestEngine.replay(save.sets, zone(), t), save, l, t)
    }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    init {
        // The clock rolls the day over (today's quests and log).
        viewModelScope.launch { while (true) { delay(60_000); now.value = System.currentTimeMillis() } }
        viewModelScope.launch { importOnce() }
        viewModelScope.launch { runCatching { app.syncQuest() } }
    }

    /** Your Liftosaur history sets your starting ranks, so a strong lifter doesn't start at the bottom of every tree. */
    private suspend fun importOnce() {
        if (app.quest.current().importedVersion >= QuestRepository.IMPORT_VERSION) return
        val records = runCatching { app.insights.history() }.getOrNull() ?: return
        val before = app.quest.current().sets.map { it.at }.toSet()
        app.quest.importFrom(records)
        val save = app.quest.current()
        val added = save.sets.filter { it.at !in before }.map { it.at }.toSet()
        if (added.isEmpty()) return
        val state = QuestEngine.replay(save.sets, zone(), System.currentTimeMillis())
        val events = state.events.filter { it.at in added }
        if (events.isNotEmpty()) {
            local.update { it.copy(celebration = Celebration("Your Liftosaur history counts", events, events.sumOf { e -> e.xp })) }
        }
    }

    fun setReps(n: Int) = local.update { it.copy(reps = n.coerceIn(1, 3600)) }

    fun log() = viewModelScope.launch {
        val u = ui.value ?: return@launch
        val node = u.focus
        val reps = u.reps
        val trial = u.local.trial != null
        val at = app.quest.log(node, reps, trial)
        local.update { it.copy(reps = null, trial = null) }
        celebrate(at, if (trial) "Trial" else null)
        app.haptics.restOver()
        runCatching { app.syncQuest() }
    }

    private suspend fun celebrate(at: Long, label: String?, ats: Set<Long> = setOf(at)) {
        val state = QuestEngine.replay(app.quest.current().sets, zone(), System.currentTimeMillis())
        val events = state.events.filter { it.at in ats }
        val earned = ats.sumOf { state.setXp[it] ?: 0 }
        if (events.isNotEmpty()) {
            val title = events.firstOrNull { it.kind == EventKind.LEVEL_UP }?.title
                ?: events.firstOrNull { it.kind == EventKind.UNLOCK }?.title
                ?: label?.let { "$it passed" }
                ?: events.first().title
            local.update { it.copy(celebration = Celebration(title, events, earned + events.sumOf { e -> e.xp })) }
        } else if (label != null) {
            local.update { it.copy(celebration = Celebration("Not this time", emptyList(), earned)) }
        }
    }

    fun undo(at: Long) = viewModelScope.launch { app.quest.undo(at); runCatching { app.syncQuest() } }

    fun focus(node: String) = viewModelScope.launch {
        app.quest.setFocus(node)
        local.update { it.copy(reps = null, trial = null, sheet = null) }
    }

    fun tree(t: Tree) = viewModelScope.launch {
        app.quest.setTree(t)
        local.update { it.copy(reps = null, trial = null, gauntlet = null) }
    }

    fun startTrial(node: String) = local.update { it.copy(trial = node, reps = null, sheet = null) }
    fun cancelTrial() = local.update { it.copy(trial = null, reps = null) }
    fun openSheet(node: String?) = local.update { it.copy(sheet = node) }
    fun dismissCelebration() = local.update { it.copy(celebration = null) }

    // ---- gauntlet: one unbroken set, switching variations without resting

    fun startGauntlet() = local.update { it.copy(gauntlet = emptyList()) }
    fun cancelGauntlet() = local.update { it.copy(gauntlet = null) }

    fun addLink(node: String) = local.update { l ->
        val start = ui.value?.state?.nodes?.get(node)?.let { if (it.best > 0) (it.best + 1) / 2 else it.node.ranks[0] } ?: 5
        l.copy(gauntlet = l.gauntlet.orEmpty() + (node to start))
    }

    fun setLink(i: Int, reps: Int) = local.update { l ->
        l.copy(gauntlet = l.gauntlet?.mapIndexed { j, p -> if (i == j) p.first to reps.coerceIn(0, 999) else p })
    }

    fun removeLink(i: Int) = local.update { l -> l.copy(gauntlet = l.gauntlet?.filterIndexed { j, _ -> j != i }) }

    fun finishGauntlet() = viewModelScope.launch {
        val links = local.value.gauntlet?.filter { it.second > 0 }.orEmpty()
        if (links.isEmpty()) { cancelGauntlet(); return@launch }
        val start = app.quest.logGauntlet(links)
        local.update { it.copy(gauntlet = null) }
        val ats = (start until start + links.size).toSet()
        celebrate(start, null, ats)
        if (local.value.celebration == null) {
            val state = QuestEngine.replay(app.quest.current().sets, zone(), System.currentTimeMillis())
            val score = QuestEngine.gauntletScore(state.today.sets.filter { it.gauntlet == start })
            local.update { it.copy(celebration = Celebration("Gauntlet: $score", emptyList(), ats.sumOf { at -> state.setXp[at] ?: 0 })) }
        }
        app.haptics.restOver()
        runCatching { app.syncQuest() }
    }
}
