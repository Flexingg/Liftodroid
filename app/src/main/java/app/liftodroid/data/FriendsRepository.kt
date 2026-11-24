package app.liftodroid.data

import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.data.remote.ApiException
import app.liftodroid.data.remote.FriendDto
import app.liftodroid.data.remote.FriendProgramDto
import app.liftodroid.data.remote.FriendProgramSummaryDto
import app.liftodroid.data.remote.FriendProgramUpdate
import app.liftodroid.data.remote.FriendProgramUpdatedDto
import app.liftodroid.data.remote.HistoryRecordDto
import app.liftodroid.data.remote.LiftosaurApi
import app.liftodroid.data.remote.LiftosaurApi.Companion.LiftoJson
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.Liftohistory
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer

data class FriendFeedItem(
    val friend: FriendDto,
    val record: HistoryRecord,
)

/**
 * Offline-first repository for friends, their history feed, and shared friend programs.
 * Caches `friends` and `friend_history_<userId>` in [CacheDao].
 */
class FriendsRepository(
    private val api: LiftosaurApi,
    private val cache: CacheDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun friends(forceRefresh: Boolean = false): List<FriendDto> {
        if (!forceRefresh) {
            readCache(KEY_FRIENDS, ListSerializer(FriendDto.serializer()))?.let { return it }
        }
        return cached(KEY_FRIENDS, ListSerializer(FriendDto.serializer())) {
            api.friends()
        }.orEmpty()
    }

    suspend fun friendHistory(userId: String, forceRefresh: Boolean = false): List<HistoryRecord> {
        val key = historyKey(userId)
        val raw = if (!forceRefresh) {
            readCache(key, ListSerializer(HistoryRecordDto.serializer()))
                ?: cached(key, ListSerializer(HistoryRecordDto.serializer())) {
                    api.friendHistory(userId).records
                }
        } else {
            cached(key, ListSerializer(HistoryRecordDto.serializer())) {
                api.friendHistory(userId).records
            }
        }
        return raw.orEmpty().map { Liftohistory.parse(it.id, it.text) }
    }

    suspend fun feed(forceRefresh: Boolean = false): List<FriendFeedItem> = coroutineScope {
        val list = friends(forceRefresh)
        val perFriend = list.map { friend ->
            async {
                runCatching { friendHistory(friend.userId, forceRefresh) }
                    .getOrElse { e ->
                        if (e is ApiException.Http && e.isAuth) throw e
                        emptyList()
                    }
                    .map { record -> FriendFeedItem(friend, record) }
            }
        }.awaitAll().flatten()

        perFriend.sortedWith(
            compareByDescending<FriendFeedItem> { it.record.date?.toEpochMilli() ?: 0L }
                .thenByDescending { it.record.id },
        )
    }

    suspend fun friendPrograms(userId: String): List<FriendProgramSummaryDto> =
        cached("friend_programs_$userId", ListSerializer(FriendProgramSummaryDto.serializer())) {
            api.friendPrograms(userId)
        }.orEmpty()

    suspend fun friendProgram(userId: String, programId: String): FriendProgramDto? =
        cached("friend_program_${userId}_$programId", FriendProgramDto.serializer()) {
            api.friendProgram(userId, programId)
        }

    suspend fun updateFriendProgram(
        userId: String,
        programId: String,
        text: String,
        base: String,
    ): FriendProgramUpdatedDto {
        val updated = api.updateFriendProgram(userId, programId, FriendProgramUpdate(text = text, base = base))
        readCache("friend_program_${userId}_$programId", FriendProgramDto.serializer())?.let { existing ->
            val next = existing.copy(text = text, base = updated.base)
            cache.put(CacheEntity("friend_program_${userId}_$programId", LiftoJson.encodeToString(FriendProgramDto.serializer(), next), now()))
        }
        return updated
    }

    private suspend fun <T> cached(key: String, serializer: KSerializer<T>, fetch: suspend () -> T): T? = try {
        fetch().also { cache.put(CacheEntity(key, LiftoJson.encodeToString(serializer, it), now())) }
    } catch (e: ApiException) {
        if (e is ApiException.Http && e.isAuth) throw e
        readCache(key, serializer)
    }

    private suspend fun <T> readCache(key: String, serializer: KSerializer<T>): T? =
        cache.get(key)?.json?.takeIf { it.isNotEmpty() }?.let {
            runCatching { LiftoJson.decodeFromString(serializer, it) }.getOrNull()
        }

    private companion object {
        const val KEY_FRIENDS = "friends"
        fun historyKey(userId: String) = "friend_history_$userId"
    }
}
