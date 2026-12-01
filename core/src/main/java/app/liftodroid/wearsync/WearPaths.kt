package app.liftodroid.wearsync

/**
 * Wearable Data Layer contract between the phone app and the watch app (same applicationId and signing key, so
 * Google Play services lets them talk). The watch works fully on its own over LTE; the phone only hands it the API
 * key and settings, and writes Health Connect for watch workouts when the watch can't.
 */
object WearPaths {
    /** Phone → watch DataItem: API key + preferences. Keys below. */
    const val CONFIG = "/liftodroid/config"
    const val KEY_API_KEY = "api_key"
    const val KEY_UNITS = "units"
    const val KEY_UPDATED = "updated_at"

    /** Watch → phone DataItem per workout: "/liftodroid/health/<startTime>" with [KEY_WORKOUT] = HealthWorkout JSON. */
    const val HEALTH_PREFIX = "/liftodroid/health/"
    const val KEY_WORKOUT = "workout"

    /** Watch → phone message: "send me the config again" (first launch on the watch). */
    const val REQUEST_CONFIG = "/liftodroid/request-config"

    /** Capability the phone app advertises (res/values/wear.xml), so the watch can find it. */
    const val PHONE_CAPABILITY = "liftodroid_phone"
}
