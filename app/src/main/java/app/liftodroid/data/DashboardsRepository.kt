package app.liftodroid.data

import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.data.remote.ApiException
import app.liftodroid.data.remote.DashboardCreate
import app.liftodroid.data.remote.DashboardDeletedDto
import app.liftodroid.data.remote.DashboardDto
import app.liftodroid.data.remote.DashboardPreviewDto
import app.liftodroid.data.remote.DashboardSummaryDto
import app.liftodroid.data.remote.DashboardUpdate
import app.liftodroid.data.remote.LiftosaurApi
import app.liftodroid.data.remote.LiftosaurApi.Companion.LiftoJson
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer

/**
 * Offline-first repository for Liftosaur dashboards and their evaluated widget previews.
 * Caches `dashboards_list`, `dashboard_<id>`, and `dashboard_preview_<id>` in [CacheDao].
 */
class DashboardsRepository(
    private val api: LiftosaurApi,
    private val cache: CacheDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun list(forceRefresh: Boolean = false): List<DashboardSummaryDto> {
        if (!forceRefresh) {
            readCache(KEY_LIST, ListSerializer(DashboardSummaryDto.serializer()))?.let { return it }
        }
        return cached(KEY_LIST, ListSerializer(DashboardSummaryDto.serializer())) {
            api.dashboards()
        }.orEmpty()
    }

    suspend fun get(id: String = "current", forceRefresh: Boolean = false): DashboardDto? {
        val key = dashboardKey(id)
        if (!forceRefresh) {
            readCache(key, DashboardDto.serializer())?.let { return it }
        }
        return cached(key, DashboardDto.serializer()) {
            api.dashboard(id)
        }
    }

    suspend fun preview(id: String, text: String, forceRefresh: Boolean = false): DashboardPreviewDto? {
        val key = previewKey(id)
        if (!forceRefresh) {
            readCache(key, DashboardPreviewDto.serializer())?.let { return it }
        }
        return cached(key, DashboardPreviewDto.serializer()) {
            api.previewDashboard(text)
        }
    }

    suspend fun create(
        name: String? = null,
        text: String,
        makeCurrent: Boolean? = null,
    ): DashboardDto {
        val created = api.createDashboard(DashboardCreate(text = text, name = name, makeCurrent = makeCurrent))
        cache.put(CacheEntity(dashboardKey(created.id), LiftoJson.encodeToString(DashboardDto.serializer(), created), now()))
        if (created.isCurrent) {
            cache.put(CacheEntity(dashboardKey("current"), LiftoJson.encodeToString(DashboardDto.serializer(), created), now()))
        }
        invalidateList()
        return created
    }

    suspend fun update(
        id: String,
        name: String? = null,
        text: String? = null,
        makeCurrent: Boolean? = null,
    ): DashboardDto {
        val updated = api.updateDashboard(id, DashboardUpdate(name = name, text = text, makeCurrent = makeCurrent))
        cache.put(CacheEntity(dashboardKey(updated.id), LiftoJson.encodeToString(DashboardDto.serializer(), updated), now()))
        if (updated.isCurrent) {
            cache.put(CacheEntity(dashboardKey("current"), LiftoJson.encodeToString(DashboardDto.serializer(), updated), now()))
        }
        if (text != null) {
            cache.put(CacheEntity(previewKey(updated.id), "", 0))
            if (updated.id != id) cache.put(CacheEntity(previewKey(id), "", 0))
        }
        invalidateList()
        return updated
    }

    suspend fun delete(id: String): DashboardDeletedDto {
        val deleted = api.deleteDashboard(id)
        cache.put(CacheEntity(dashboardKey(id), "", 0))
        cache.put(CacheEntity(previewKey(id), "", 0))
        invalidateList()
        return deleted
    }

    private suspend fun invalidateList() {
        cache.put(CacheEntity(KEY_LIST, "", 0))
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
        const val KEY_LIST = "dashboards_list"
        fun dashboardKey(id: String) = "dashboard_$id"
        fun previewKey(id: String) = "dashboard_preview_$id"
    }
}
