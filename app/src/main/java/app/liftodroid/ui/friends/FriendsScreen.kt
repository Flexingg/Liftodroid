@file:OptIn(ExperimentalMaterial3Api::class)

package app.liftodroid.ui.friends

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.liftodroid.AppContainer
import app.liftodroid.data.FriendFeedItem
import app.liftodroid.data.remote.ApiException
import app.liftodroid.data.remote.FriendDto
import app.liftodroid.data.remote.FriendProgramDto
import app.liftodroid.data.remote.FriendProgramSummaryDto
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.Weight
import app.liftodroid.domain.describe
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.LocalHazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class FriendsTab { Feed, Friends }

enum class FriendDetailTab { Workouts, Programs }

data class FriendsUiState(
    val selectedTab: FriendsTab = FriendsTab.Feed,
    val friends: List<FriendDto> = emptyList(),
    val feed: List<FriendFeedItem> = emptyList(),
    val selectedFriend: FriendDto? = null,
    val detailTab: FriendDetailTab = FriendDetailTab.Workouts,
    val friendHistory: List<HistoryRecord> = emptyList(),
    val friendPrograms: List<FriendProgramSummaryDto> = emptyList(),
    val openedProgram: FriendProgramDto? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val loadingDetails: Boolean = false,
    val loadingProgram: Boolean = false,
    val savingProgram: Boolean = false,
    val programSaved: Boolean = false,
    val error: String? = null,
    val detailError: String? = null,
    val conflictError: String? = null,
)

class FriendsViewModel(private val app: AppContainer) : ViewModel() {
    private val _ui = MutableStateFlow(FriendsUiState())
    val ui: StateFlow<FriendsUiState> = _ui.asStateFlow()

    init {
        load(forceRefresh = false)
    }

    fun selectTab(tab: FriendsTab) {
        _ui.update { it.copy(selectedTab = tab) }
    }

    fun selectDetailTab(tab: FriendDetailTab) {
        _ui.update { it.copy(detailTab = tab) }
    }

    fun refresh() = load(forceRefresh = true)

    fun load(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            _ui.update {
                it.copy(
                    loading = it.friends.isEmpty() && it.feed.isEmpty(),
                    refreshing = forceRefresh,
                    error = null,
                )
            }
            try {
                val feed = app.friends.feed(forceRefresh)
                // feed(forceRefresh) already updates the cached friends list.
                val friends = app.friends.friends(forceRefresh = false)
                _ui.update {
                    it.copy(
                        friends = friends,
                        feed = feed,
                        loading = false,
                        refreshing = false,
                        error = null,
                    )
                }
            } catch (e: ApiException.Http) {
                _ui.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        error = if (e.isAuth) "Reconnect your Liftosaur API key in Settings to view friends." else "Couldn't load friends: ${e.message}",
                    )
                }
            } catch (e: ApiException.Offline) {
                _ui.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        error = "No connection. Showing cached data if available.",
                    )
                }
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        error = e.message ?: "Couldn't load friends.",
                    )
                }
            }
        }
    }

    fun loadFriendDetails(friend: FriendDto, forceRefresh: Boolean = false) {
        _ui.update {
            it.copy(
                selectedFriend = friend,
                detailTab = FriendDetailTab.Workouts,
                friendHistory = emptyList(),
                friendPrograms = emptyList(),
                openedProgram = null,
                loadingDetails = true,
                detailError = null,
                conflictError = null,
                programSaved = false,
            )
        }
        viewModelScope.launch {
            try {
                coroutineScope {
                    val historyTask = async { app.friends.friendHistory(friend.userId, forceRefresh) }
                    val programsTask = if (friend.canEditPrograms) {
                        async { app.friends.friendPrograms(friend.userId) }
                    } else {
                        null
                    }
                    val history = historyTask.await()
                    val programs = programsTask?.await().orEmpty()
                    _ui.update { current ->
                        if (current.selectedFriend?.userId != friend.userId) current
                        else current.copy(
                            friendHistory = history,
                            friendPrograms = programs,
                            loadingDetails = false,
                            detailError = null,
                        )
                    }
                }
            } catch (e: ApiException.Http) {
                _ui.update {
                    it.copy(
                        loadingDetails = false,
                        detailError = "Couldn't load friend details: ${e.message}",
                    )
                }
            } catch (e: ApiException.Offline) {
                _ui.update {
                    it.copy(
                        loadingDetails = false,
                        detailError = "No connection. Showing cached data if available.",
                    )
                }
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        loadingDetails = false,
                        detailError = e.message ?: "Couldn't load friend details.",
                    )
                }
            }
        }
    }

    fun closeFriendDetails() {
        _ui.update {
            it.copy(
                selectedFriend = null,
                friendHistory = emptyList(),
                friendPrograms = emptyList(),
                openedProgram = null,
                loadingDetails = false,
                loadingProgram = false,
                savingProgram = false,
                programSaved = false,
                detailError = null,
                conflictError = null,
            )
        }
    }

    fun openFriendProgram(userId: String, programId: String) {
        _ui.update {
            it.copy(
                loadingProgram = true,
                detailError = null,
                conflictError = null,
                programSaved = false,
            )
        }
        viewModelScope.launch {
            try {
                val program = app.friends.friendProgram(userId, programId)
                _ui.update {
                    if (program == null) {
                        it.copy(
                            loadingProgram = false,
                            detailError = "Couldn't load this program. Check your connection and try again.",
                        )
                    } else {
                        it.copy(
                            openedProgram = program.copy(ownerId = program.ownerId.ifBlank { userId }),
                            loadingProgram = false,
                            conflictError = null,
                            detailError = null,
                        )
                    }
                }
            } catch (e: ApiException.Http) {
                _ui.update {
                    it.copy(
                        loadingProgram = false,
                        detailError = "Couldn't load program: ${e.message}",
                    )
                }
            } catch (e: ApiException.Offline) {
                _ui.update {
                    it.copy(
                        loadingProgram = false,
                        detailError = "No connection. Loading a friend's program requires being online.",
                    )
                }
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        loadingProgram = false,
                        detailError = e.message ?: "Couldn't load program.",
                    )
                }
            }
        }
    }

    fun closeProgram() {
        _ui.update {
            it.copy(
                openedProgram = null,
                loadingProgram = false,
                savingProgram = false,
                programSaved = false,
                conflictError = null,
                detailError = null,
            )
        }
    }

    fun saveFriendProgram(userId: String, programId: String, newText: String, base: String) {
        _ui.update {
            it.copy(
                savingProgram = true,
                conflictError = null,
                detailError = null,
                programSaved = false,
            )
        }
        viewModelScope.launch {
            try {
                val updated = app.friends.updateFriendProgram(userId, programId, newText, base)
                _ui.update { state ->
                    state.copy(
                        openedProgram = state.openedProgram?.copy(text = newText, base = updated.base),
                        savingProgram = false,
                        programSaved = true,
                        conflictError = null,
                        detailError = null,
                    )
                }
            } catch (e: ApiException.Http) {
                if (e.status == 409) {
                    _ui.update {
                        it.copy(
                            savingProgram = false,
                            conflictError = "Conflict: this program was updated on Liftosaur since you loaded it. Reload the latest version before saving.",
                        )
                    }
                } else {
                    _ui.update {
                        it.copy(
                            savingProgram = false,
                            detailError = "Couldn't save program (${e.status}): ${e.message}",
                        )
                    }
                }
            } catch (e: ApiException.Offline) {
                _ui.update {
                    it.copy(
                        savingProgram = false,
                        detailError = "No connection. Saving a friend's program requires being online.",
                    )
                }
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        savingProgram = false,
                        detailError = e.message ?: "Couldn't save program.",
                    )
                }
            }
        }
    }
}

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM").withZone(ZoneId.systemDefault())
private val yearDayFmt = DateTimeFormatter.ofPattern("d MMM yyyy").withZone(ZoneId.systemDefault())

@Composable
fun FriendsContent(app: AppContainer, bottomPad: Dp, modifier: Modifier = Modifier) {
    val vm: FriendsViewModel = viewModel { FriendsViewModel(app) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val c = Flow.colors

    PullToRefreshBox(
        isRefreshing = ui.refreshing,
        onRefresh = vm::refresh,
        modifier = modifier.fillMaxSize().background(c.bgBase),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().haze(LocalHazeState.current),
            contentPadding = PaddingValues(
                start = FlowSpace.screenMargin,
                end = FlowSpace.screenMargin,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + FlowSpace.s24,
                bottom = bottomPad + FlowSpace.s24,
            ),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Friends", style = Flow.type.titleLg, color = c.textPrimary)
                        if (ui.friends.isNotEmpty()) {
                            Text(
                                "${ui.friends.size} ${if (ui.friends.size == 1) "connection" else "connections"}",
                                style = Flow.type.caption,
                                color = c.textSecondary,
                            )
                        }
                    }
                    FlowTonalIconButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "Refresh friends",
                        onClick = vm::refresh,
                    )
                }
            }

            item {
                FlowSegmented(
                    options = listOf(
                        FriendsTab.Feed to "Feed",
                        FriendsTab.Friends to "Friends",
                    ),
                    selected = ui.selectedTab,
                    onSelect = vm::selectTab,
                )
            }

            ui.error?.let { msg ->
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .flowCard(FlowRadius.card, glow = c.warning)
                            .padding(FlowSpace.s16),
                    ) {
                        Text(msg, style = Flow.type.body, color = c.warning)
                    }
                }
            }

            if (ui.loading) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = FlowSpace.s24),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = c.accent, strokeWidth = 2.dp)
                        Spacer(Modifier.width(FlowSpace.s12))
                        Text("Loading friends…", style = Flow.type.body, color = c.textSecondary)
                    }
                }
            } else if (ui.friends.isEmpty()) {
                item { FriendsEmptyCard() }
            } else {
                when (ui.selectedTab) {
                    FriendsTab.Feed -> {
                        if (ui.feed.isEmpty()) {
                            item {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .flowCard(FlowRadius.card)
                                        .padding(FlowSpace.s20),
                                    verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
                                ) {
                                    Text("No workouts in feed yet", style = Flow.type.headline, color = c.textPrimary)
                                    Text(
                                        "Once your friends log workouts in Liftosaur, their sessions will appear here chronologically.",
                                        style = Flow.type.body,
                                        color = c.textSecondary,
                                    )
                                }
                            }
                        } else {
                            items(ui.feed, key = { "${it.friend.userId}_${it.record.id}" }) { item ->
                                FriendFeedCard(
                                    item = item,
                                    onOpenFriend = { vm.loadFriendDetails(item.friend) },
                                )
                            }
                        }
                    }

                    FriendsTab.Friends -> {
                        items(ui.friends, key = { it.userId }) { friend ->
                            FriendListRow(
                                friend = friend,
                                onClick = { vm.loadFriendDetails(friend) },
                            )
                        }
                    }
                }
            }
        }
    }

    ui.selectedFriend?.let { friend ->
        FriendDetailSheet(
            friend = friend,
            ui = ui,
            onDismiss = vm::closeFriendDetails,
            onRefresh = { vm.loadFriendDetails(friend, forceRefresh = true) },
            onSelectTab = vm::selectDetailTab,
            onOpenProgram = { programId -> vm.openFriendProgram(friend.userId, programId) },
        )
    }

    if (ui.openedProgram != null || ui.loadingProgram) {
        val selectedFriend = ui.selectedFriend
        FriendProgramSheet(
            friend = selectedFriend,
            program = ui.openedProgram,
            loading = ui.loadingProgram,
            saving = ui.savingProgram,
            saved = ui.programSaved,
            conflictError = ui.conflictError,
            error = ui.detailError,
            onDismiss = vm::closeProgram,
            onReload = {
                val p = ui.openedProgram
                val uid = p?.ownerId?.ifBlank { selectedFriend?.userId.orEmpty() } ?: selectedFriend?.userId
                val pid = p?.id
                if (!uid.isNullOrBlank() && !pid.isNullOrBlank()) {
                    vm.openFriendProgram(uid, pid)
                }
            },
            onSave = { newText ->
                val p = ui.openedProgram ?: return@FriendProgramSheet
                val uid = p.ownerId.ifBlank { selectedFriend?.userId.orEmpty() }
                if (uid.isNotBlank()) {
                    vm.saveFriendProgram(uid, p.id, newText, p.base)
                }
            },
        )
    }
}

@Composable
private fun FriendsEmptyCard() {
    val c = Flow.colors
    Column(
        Modifier
            .fillMaxWidth()
            .flowCard(FlowRadius.card)
            .padding(FlowSpace.s20),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(c.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Group, contentDescription = null, tint = c.accent)
            }
            Text("No friends connected yet", style = Flow.type.headline, color = c.textPrimary)
        }
        Text(
            "Friends are managed directly in Liftosaur (Me → Friends → Invite). Once connected, their logged workouts and any shared programs appear here automatically.",
            style = Flow.type.body,
            color = c.textSecondary,
        )
    }
}

@Composable
private fun FriendAvatar(friend: FriendDto, size: Dp = 40.dp) {
    val c = Flow.colors
    val initials = remember(friend.userId, friend.nickname) { friendInitials(friend) }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(c.accent.copy(alpha = 0.16f))
            .border(1.dp, c.accent.copy(alpha = 0.32f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            style = if (size >= 44.dp) Flow.type.headline else Flow.type.label,
            color = c.accent,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionChips(friend: FriendDto, modifier: Modifier = Modifier) {
    val c = Flow.colors
    if (!friend.canSeeNotes && !friend.canEditPrograms) {
        Text("Workouts only", style = Flow.type.caption, color = c.textTertiary, modifier = modifier)
        return
    }
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s4),
    ) {
        if (friend.canSeeNotes) {
            StatusChip(label = "Notes", color = c.rest)
        }
        if (friend.canEditPrograms) {
            StatusChip(label = "Coach / Programs", color = c.accent)
        }
    }
}

@Composable
private fun StatusChip(label: String, color: Color) {
    Box(
        Modifier
            .clip(FlowRadius.pill)
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(label, style = Flow.type.caption, color = color)
    }
}

@Composable
private fun FriendListRow(friend: FriendDto, onClick: () -> Unit) {
    val c = Flow.colors
    val displayName = friendDisplayName(friend)
    Row(
        Modifier
            .fillMaxWidth()
            .flowPressable { onClick() }
            .flowCard(FlowRadius.card)
            .padding(FlowSpace.s16)
            .semantics(mergeDescendants = true) { contentDescription = "$displayName. Open friend details" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FriendAvatar(friend, size = 44.dp)
        Spacer(Modifier.width(FlowSpace.s12))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                Text(
                    displayName,
                    style = Flow.type.headline,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!friend.nickname.isNullOrBlank()) {
                    Text(
                        shortUserId(friend.userId),
                        style = Flow.type.caption,
                        color = c.textTertiary,
                        maxLines = 1,
                    )
                }
            }
            PermissionChips(friend)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = c.textTertiary)
    }
}

@Composable
private fun FriendFeedCard(
    item: FriendFeedItem,
    onOpenFriend: () -> Unit,
) {
    val c = Flow.colors
    val r = item.record
    val friend = item.friend
    var expanded by rememberSaveable("${friend.userId}_${r.id}") { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .flowPressable { expanded = !expanded }
            .flowCard(FlowRadius.card)
            .animateContentSize(Flow.motion.morph())
            .padding(FlowSpace.s16),
    ) {
        // Tapping the friend header opens the Friend Detail sheet.
        Row(
            Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.sm))
                .flowPressable(small = true, onClick = onOpenFriend)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FriendAvatar(friend, size = 38.dp)
            Spacer(Modifier.width(FlowSpace.s12))
            Column(Modifier.weight(1f)) {
                Text(
                    friendDisplayName(friend),
                    style = Flow.type.headline,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val timeLabel = formatRelativeOrDate(r.date)
                val meta = listOfNotNull(
                    timeLabel.takeIf { it.isNotEmpty() },
                    r.durationSec?.let { "${it / 60} min" },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, style = Flow.type.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            r.totalVolume.entries.firstOrNull()?.let { (u, v) ->
                Text(
                    "${Weight.formatNumber(v / 1000)}k ${u.suffix}",
                    style = Flow.type.label,
                    color = c.accent,
                )
                Spacer(Modifier.width(4.dp))
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = "View friend", tint = c.textTertiary, modifier = Modifier.size(18.dp))
        }

        Spacer(Modifier.height(FlowSpace.s12))
        HorizontalDivider(color = c.divider)
        Spacer(Modifier.height(FlowSpace.s12))

        WorkoutRecordBody(
            r = r,
            showNotes = friend.canSeeNotes,
            expanded = expanded,
        )
    }
}

@Composable
private fun FriendHistoryCard(
    r: HistoryRecord,
    canSeeNotes: Boolean,
) {
    var expanded by rememberSaveable("friend_hist_${r.id}") { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .flowPressable { expanded = !expanded }
            .flowCard(FlowRadius.card)
            .animateContentSize(Flow.motion.morph())
            .padding(FlowSpace.s16),
    ) {
        val c = Flow.colors
        val subtitle = listOfNotNull(
            r.date?.let(dayFmt::format),
            r.program.takeIf { r.dayName != null },
            r.durationSec?.let { "${it / 60} min" },
        ).joinToString(" · ")
        Row {
            Column(Modifier.weight(1f)) {
                Text(r.dayName ?: r.program ?: "Workout", style = Flow.type.headline, color = c.textPrimary)
                Text(
                    subtitle.ifEmpty { r.rawTitle.orEmpty() },
                    style = Flow.type.caption,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            r.totalVolume.entries.firstOrNull()?.let { (u, v) ->
                Text("${Weight.formatNumber(v / 1000)}k ${u.suffix}", style = Flow.type.label, color = c.textSecondary)
            }
        }
        Spacer(Modifier.height(FlowSpace.s8))
        WorkoutExerciseBlock(r = r, subtitleEmpty = subtitle.isEmpty(), showNotes = canSeeNotes, expanded = expanded)
    }
}

@Composable
private fun WorkoutRecordBody(
    r: HistoryRecord,
    showNotes: Boolean,
    expanded: Boolean,
) {
    val c = Flow.colors
    val programLabel = r.program?.takeIf { it.isNotBlank() }
    val dayLabel = r.dayName?.takeIf { it.isNotBlank() }
    val title = when {
        programLabel != null && dayLabel != null -> "$programLabel · $dayLabel"
        dayLabel != null -> dayLabel
        programLabel != null -> programLabel
        else -> r.rawTitle ?: "Workout"
    }
    Text(title, style = Flow.type.bodyLg, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(FlowSpace.s8))
    WorkoutExerciseBlock(r = r, subtitleEmpty = false, showNotes = showNotes, expanded = expanded)
}

@Composable
private fun WorkoutExerciseBlock(
    r: HistoryRecord,
    subtitleEmpty: Boolean,
    showNotes: Boolean,
    expanded: Boolean,
) {
    val c = Flow.colors
    if (r.exercises.isEmpty()) {
        val all = r.raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val lines = if (subtitleEmpty && all.isNotEmpty()) all.drop(1) else all
        (if (expanded) lines else lines.take(2)).forEach {
            Text(it, style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(vertical = 2.dp))
        }
        if (!expanded && lines.size > 2) {
            Text("Tap for the full record", style = Flow.type.caption, color = c.accent)
        }
        if (showNotes) {
            r.note?.let {
                Text("“$it”", style = Flow.type.body, color = c.textSecondary, modifier = Modifier.padding(top = FlowSpace.s8))
            }
        }
        return
    }

    val shown = if (expanded) r.exercises else r.exercises.take(4)
    shown.forEach { e ->
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text(e.label, style = Flow.type.body, color = c.textPrimary)
                Text(e.sets.describe(), style = Flow.type.label, color = c.textSecondary)
                if (e.warmups.isNotEmpty()) {
                    Text("Warm-up: ${e.warmups.describe()}", style = Flow.type.caption, color = c.textTertiary)
                }
                if (showNotes) {
                    e.note?.let { Text("“$it”", style = Flow.type.caption, color = c.textSecondary) }
                }
            }
        } else {
            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        e.name,
                        style = Flow.type.body,
                        color = c.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = FlowSpace.s8),
                    )
                    Text(
                        e.sets.describe(),
                        style = Flow.type.caption,
                        color = c.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (showNotes) {
                    e.note?.let { Text("“$it”", style = Flow.type.caption, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
    if (!expanded && r.exercises.size > 4) {
        Text("+${r.exercises.size - 4} more exercises", style = Flow.type.caption, color = c.accent, modifier = Modifier.padding(top = 4.dp))
    }
    if (showNotes) {
        r.note?.let {
            Text("“$it”", style = Flow.type.body, color = c.textSecondary, modifier = Modifier.padding(top = FlowSpace.s8))
        }
    }
}

@Composable
private fun FriendDetailSheet(
    friend: FriendDto,
    ui: FriendsUiState,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onSelectTab: (FriendDetailTab) -> Unit,
    onOpenProgram: (String) -> Unit,
) {
    val c = Flow.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surfaceSolid,
        shape = FlowRadius.sheet,
    ) {
        LazyColumn(
            modifier = Modifier.navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = FlowSpace.screenMargin,
                end = FlowSpace.screenMargin,
                bottom = FlowSpace.s32,
            ),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    FriendAvatar(friend, size = 48.dp)
                    Spacer(Modifier.width(FlowSpace.s12))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            friendDisplayName(friend),
                            style = Flow.type.titleMd,
                            color = c.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        PermissionChips(friend)
                    }
                    FlowTonalIconButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "Reload friend details",
                        onClick = onRefresh,
                    )
                }
            }

            if (friend.canEditPrograms) {
                item {
                    FlowSegmented(
                        options = listOf(
                            FriendDetailTab.Workouts to "Workouts",
                            FriendDetailTab.Programs to "Programs",
                        ),
                        selected = ui.detailTab,
                        onSelect = onSelectTab,
                    )
                }
            } else {
                item {
                    Text("Workouts", style = Flow.type.headline, color = c.textPrimary)
                }
            }

            ui.detailError?.let { err ->
                if (ui.openedProgram == null) {
                    item {
                        Text(err, style = Flow.type.body, color = c.warning)
                    }
                }
            }

            if (ui.loadingDetails) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = FlowSpace.s24),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = c.accent, strokeWidth = 2.dp)
                        Spacer(Modifier.width(FlowSpace.s12))
                        Text("Loading…", style = Flow.type.body, color = c.textSecondary)
                    }
                }
            } else {
                val activeTab = if (friend.canEditPrograms) ui.detailTab else FriendDetailTab.Workouts
                when (activeTab) {
                    FriendDetailTab.Workouts -> {
                        if (ui.friendHistory.isEmpty()) {
                            item {
                                Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
                                    Text("No workouts logged yet.", style = Flow.type.body, color = c.textSecondary)
                                }
                            }
                        } else {
                            items(ui.friendHistory, key = { it.id }) { record ->
                                FriendHistoryCard(r = record, canSeeNotes = friend.canSeeNotes)
                            }
                        }
                    }

                    FriendDetailTab.Programs -> {
                        if (ui.friendPrograms.isEmpty()) {
                            item {
                                Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
                                    Text("No programs shared.", style = Flow.type.body, color = c.textSecondary)
                                }
                            }
                        } else {
                            items(ui.friendPrograms, key = { it.id }) { program ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .flowPressable { onOpenProgram(program.id) }
                                        .flowCard(FlowRadius.card)
                                        .padding(FlowSpace.s16),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            program.name.ifBlank { "Untitled program" },
                                            style = Flow.type.headline,
                                            color = c.textPrimary,
                                        )
                                        if (program.isCurrent) {
                                            StatusChip(label = "Current", color = c.success)
                                        }
                                    }
                                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = c.textTertiary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FriendProgramSheet(
    friend: FriendDto?,
    program: FriendProgramDto?,
    loading: Boolean,
    saving: Boolean,
    saved: Boolean,
    conflictError: String?,
    error: String?,
    onDismiss: () -> Unit,
    onReload: () -> Unit,
    onSave: (String) -> Unit,
) {
    val c = Flow.colors
    var editing by rememberSaveable(program?.id) { mutableStateOf(false) }
    var draft by remember(program?.id, program?.base, program?.text) { mutableStateOf(program?.text.orEmpty()) }
    var initializedFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    if (program != null) {
        val key = program.id to program.base
        if (initializedFor != key) {
            initializedFor = key
            draft = program.text
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surfaceSolid,
        shape = FlowRadius.sheet,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FlowSpace.screenMargin)
                .padding(bottom = FlowSpace.s32),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        program?.name?.ifBlank { "Program" } ?: "Loading program…",
                        style = Flow.type.titleMd,
                        color = c.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8), verticalAlignment = Alignment.CenterVertically) {
                        friend?.let {
                            Text(friendDisplayName(it), style = Flow.type.caption, color = c.textSecondary)
                        }
                        if (program?.isCurrent == true) {
                            StatusChip(label = "Current", color = c.success)
                        }
                    }
                }
                FlowTonalIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "Close program",
                    onClick = onDismiss,
                )
            }

            if (loading && program == null) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = FlowSpace.s24),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = c.accent, strokeWidth = 2.dp)
                    Spacer(Modifier.width(FlowSpace.s12))
                    Text("Loading Liftoscript…", style = Flow.type.body, color = c.textSecondary)
                }
                return@Column
            }

            if (program == null) {
                error?.let { Text(it, style = Flow.type.body, color = c.warning) }
                return@Column
            }

            FlowSegmented(
                options = listOf(false to "View", true to "Edit program"),
                selected = editing,
                onSelect = { editing = it },
            )

            conflictError?.let { msg ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .flowCard(FlowRadius.card, glow = c.danger)
                        .padding(FlowSpace.s16),
                    verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = c.danger, modifier = Modifier.size(18.dp))
                        Text("Version conflict", style = Flow.type.headline, color = c.danger)
                    }
                    Text(msg, style = Flow.type.body, color = c.textSecondary)
                    FlowButton(
                        text = "Reload latest",
                        onClick = onReload,
                        style = FlowButtonStyle.Tonal,
                        color = c.danger,
                        height = 44.dp,
                        icon = Icons.Rounded.Refresh,
                    )
                }
            }

            error?.let { msg ->
                Text(msg, style = Flow.type.body, color = c.warning)
            }

            if (saved && conflictError == null && error == null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.sm))
                        .background(c.success.copy(alpha = 0.14f))
                        .padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s8),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = c.success, modifier = Modifier.size(18.dp))
                    Text("Saved to Liftosaur", style = Flow.type.label, color = c.success)
                }
            }

            if (!editing) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .flowCard(FlowRadius.card)
                        .padding(FlowSpace.s16),
                ) {
                    SelectionContainer {
                        Text(
                            text = program.text.ifBlank { "// Empty program" },
                            style = Flow.type.caption.copy(
                                fontFamily = FontFamily.Monospace,
                                lineHeight = Flow.type.body.lineHeight,
                            ),
                            color = c.textPrimary,
                        )
                    }
                }
                FlowButton(
                    text = "Edit program",
                    onClick = { editing = true },
                    modifier = Modifier.fillMaxWidth(),
                    style = FlowButtonStyle.Tonal,
                    icon = Icons.Rounded.Edit,
                    height = 52.dp,
                )
            } else {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("Liftoscript") },
                    textStyle = Flow.type.caption.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = Flow.type.body.lineHeight,
                        color = c.textPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp, max = 420.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = c.accent,
                        unfocusedBorderColor = c.divider,
                        focusedLabelColor = c.accent,
                        unfocusedLabelColor = c.textSecondary,
                        cursorColor = c.accent,
                    ),
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
                ) {
                    FlowButton(
                        text = "Cancel",
                        onClick = {
                            draft = program.text
                            editing = false
                        },
                        modifier = Modifier.weight(1f),
                        style = FlowButtonStyle.Tonal,
                        enabled = !saving,
                        height = 52.dp,
                    )
                    FlowButton(
                        text = if (saving) "Saving…" else "Save",
                        onClick = { onSave(draft) },
                        modifier = Modifier.weight(1f),
                        style = FlowButtonStyle.Primary,
                        enabled = !saving,
                        icon = Icons.Rounded.Check,
                        height = 52.dp,
                    )
                }
            }
        }
    }
}

private fun friendDisplayName(friend: FriendDto): String =
    friend.nickname?.trim()?.takeIf { it.isNotEmpty() } ?: shortUserId(friend.userId)

private fun shortUserId(userId: String): String =
    if (userId.length <= 12) userId else "${userId.take(6)}…${userId.takeLast(4)}"

private fun friendInitials(friend: FriendDto): String {
    val name = friend.nickname?.trim()?.takeIf { it.isNotEmpty() }
    if (name != null) {
        val parts = name.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return if (parts.size >= 2) {
            "${parts[0].first().uppercaseChar()}${parts[1].first().uppercaseChar()}"
        } else {
            name.take(2).uppercase()
        }
    }
    val alnum = friend.userId.filter { it.isLetterOrDigit() }
    return alnum.take(2).uppercase().ifEmpty { "?" }
}

private fun formatRelativeOrDate(instant: Instant?, now: Instant = Instant.now()): String {
    if (instant == null) return ""
    val diff = Duration.between(instant, now)
    if (diff.isNegative) return dayFmt.format(instant)
    val mins = diff.toMinutes()
    val hours = diff.toHours()
    val days = diff.toDays()
    return when {
        mins < 1 -> "Just now"
        mins < 60 -> "${mins}m ago"
        hours < 24 -> "${hours}h ago"
        days < 7 -> "${days}d ago · ${dayFmt.format(instant)}"
        else -> {
            val z = ZoneId.systemDefault()
            if (instant.atZone(z).year == now.atZone(z).year) dayFmt.format(instant)
            else yearDayFmt.format(instant)
        }
    }
}
